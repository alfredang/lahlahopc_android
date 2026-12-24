package com.tertiaryinfotech.plannerapp.workforce.mcp

import com.tertiaryinfotech.plannerapp.workforce.model.bool
import com.tertiaryinfotech.plannerapp.workforce.model.obj
import com.tertiaryinfotech.plannerapp.workforce.model.objects
import com.tertiaryinfotech.plannerapp.workforce.model.strOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit

class McpException(message: String) : Exception(message)

data class McpTool(val name: String, val description: String, val inputSchema: JsonObject)

data class McpCallResult(val text: String, val isError: Boolean)

/** Remote MCP over Streamable HTTP: JSON-RPC 2.0 over POST, answers as JSON or as an event stream. */
class McpClient(
    private val appVersion: String,
    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .callTimeout(120, TimeUnit.SECONDS)
        .build(),
) {
    fun session(url: String, token: String?): Session = Session(url, token?.takeIf { it.isNotBlank() })

    /** One connection to one server. Calls block; use them from a background thread. */
    inner class Session(private val url: String, private val token: String?) {
        private var sessionId: String? = null
        private var protocol: String? = null
        private var nextId = 1L
        private var ready = false

        @Synchronized
        fun initialize() {
            sessionId = null
            protocol = null
            val params = JsonObject(
                mapOf(
                    "protocolVersion" to JsonPrimitive(PROTOCOL),
                    "capabilities" to JsonObject(emptyMap()),
                    "clientInfo" to JsonObject(
                        mapOf("name" to JsonPrimitive(CLIENT_NAME), "version" to JsonPrimitive(appVersion)),
                    ),
                ),
            )
            val (result, response) = rpc("initialize", params, retryOnExpired = false)
            response.header("Mcp-Session-Id")?.takeIf { it.isNotBlank() }?.let { sessionId = it }
            protocol = result.strOrNull("protocolVersion") ?: PROTOCOL
            notify("notifications/initialized")
            ready = true
        }

        /** Every tool the server lists (follows `nextCursor`, at most 200). */
        @Synchronized
        fun listTools(): List<McpTool> {
            if (!ready) initialize()
            val tools = ArrayList<McpTool>()
            var cursor: String? = null
            do {
                val params = if (cursor == null) JsonObject(emptyMap()) else JsonObject(mapOf("cursor" to JsonPrimitive(cursor)))
                val (result, _) = rpc("tools/list", params)
                for (t in result.objects("tools")) {
                    val name = t.strOrNull("name") ?: continue
                    tools += McpTool(name, t.strOrNull("description").orEmpty(), t.obj("inputSchema") ?: EMPTY_SCHEMA)
                    if (tools.size >= MAX_TOOLS) return tools
                }
                cursor = result.strOrNull("nextCursor")?.takeIf { it.isNotEmpty() }
            } while (cursor != null)
            return tools
        }

        @Synchronized
        fun call(name: String, arguments: JsonObject): McpCallResult {
            if (!ready) initialize()
            val (result, _) = rpc("tools/call", JsonObject(mapOf("name" to JsonPrimitive(name), "arguments" to arguments)))
            val text = result.objects("content").joinToString("\n") {
                if (it.strOrNull("type") == "text") it.strOrNull("text").orEmpty()
                else "[${it.strOrNull("type") ?: "unknown"} content]"
            }
            return McpCallResult(text, result.bool("isError", false))
        }

        private fun request(body: JsonObject): Request {
            val b = Request.Builder().url(url)
                .header("Content-Type", "application/json")
                .header("Accept", "application/json, text/event-stream")
            token?.let { b.header("Authorization", "Bearer $it") }
            sessionId?.let { b.header("Mcp-Session-Id", it) }
            protocol?.let { b.header("MCP-Protocol-Version", it) }
            return b.post(body.toString().toRequestBody(JSON)).build()
        }

        private fun notify(method: String) {
            val body = JsonObject(mapOf("jsonrpc" to JsonPrimitive("2.0"), "method" to JsonPrimitive(method)))
            try {
                http.newCall(request(body)).execute().close() // 202 or 200; the body is ignored
            } catch (e: IOException) {
                throw McpException("Could not reach the server: ${e.message}")
            }
        }

        private fun rpc(method: String, params: JsonObject, retryOnExpired: Boolean = true): Pair<JsonObject, Response> {
            val id = nextId++
            val body = JsonObject(
                mapOf(
                    "jsonrpc" to JsonPrimitive("2.0"), "id" to JsonPrimitive(id),
                    "method" to JsonPrimitive(method), "params" to params,
                ),
            )
            val hadSession = sessionId != null
            val response = try {
                http.newCall(request(body)).execute()
            } catch (e: IOException) {
                throw McpException("Could not reach the server: ${e.message}")
            } catch (e: IllegalArgumentException) {
                throw McpException("The connector URL is not valid.")
            }
            response.use {
                if (it.code == 404 && hadSession && retryOnExpired) {
                    // The session ended: start a new one and retry once.
                    initialize()
                    return rpc(method, params, retryOnExpired = false)
                }
                if (it.code !in 200..299) {
                    val detail = runCatching { it.body?.string().orEmpty().trim().take(200) }.getOrDefault("")
                    throw McpException("HTTP ${it.code}" + if (detail.isEmpty()) "" else ": $detail")
                }
                val message = if (it.header("Content-Type").orEmpty().contains("text/event-stream")) {
                    readEventStream(it, id)
                } else {
                    parse(it.body?.string().orEmpty())?.takeIf { m -> idOf(m) == id }
                } ?: throw McpException("The server did not answer \"$method\".")
                message.obj("error")?.let { err ->
                    throw McpException(err.strOrNull("message") ?: "The server returned an error.")
                }
                return (message.obj("result") ?: JsonObject(emptyMap())) to it
            }
        }

        /** Reads events until the JSON-RPC message with our id arrives. */
        private fun readEventStream(response: Response, id: Long): JsonObject? {
            val source = response.body?.source() ?: return null
            val data = StringBuilder()
            var hasData = false
            while (true) {
                val line = try { source.readUtf8Line() } catch (e: IOException) { null }
                if (line == null || line.isEmpty()) {
                    if (hasData) {
                        val message = parse(data.toString())
                        if (message != null && idOf(message) == id) return message
                    }
                    data.setLength(0)
                    hasData = false
                    if (line == null) return null
                    continue
                }
                if (line.startsWith("data:")) {
                    if (hasData) data.append('\n')
                    data.append(line.removePrefix("data:").removePrefix(" "))
                    hasData = true
                }
            }
        }
    }

    companion object {
        const val PROTOCOL = "2025-06-18"
        const val CLIENT_NAME = "LahLah OPC"
        const val MAX_TOOLS = 200
        private val JSON = "application/json".toMediaType()
        private val EMPTY_SCHEMA = JsonObject(mapOf("type" to JsonPrimitive("object"), "properties" to JsonObject(emptyMap())))

        private fun parse(text: String): JsonObject? = runCatching { Json.parseToJsonElement(text) as? JsonObject }.getOrNull()

        private fun idOf(message: JsonObject): Long? {
            val id: JsonElement = message["id"] ?: return null
            if (id is JsonNull) return null
            return (id as? JsonPrimitive)?.let { it.longOrNull ?: it.content.toLongOrNull() }
        }

        /** Connector name → slug: lowercase, runs of anything but a-z and 0-9 become `_`, trimmed. */
        fun slug(connectorName: String): String =
            connectorName.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_')

        /** `<slug>__<tool>`, cut to 64 characters. */
        fun toolName(connectorName: String, tool: String): String = "${slug(connectorName)}__$tool".take(64)
    }
}

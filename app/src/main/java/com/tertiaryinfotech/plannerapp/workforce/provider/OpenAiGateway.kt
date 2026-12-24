package com.tertiaryinfotech.plannerapp.workforce.provider

import com.tertiaryinfotech.plannerapp.workforce.model.list
import com.tertiaryinfotech.plannerapp.workforce.model.obj
import com.tertiaryinfotech.plannerapp.workforce.model.objects
import com.tertiaryinfotech.plannerapp.workforce.model.strOrNull
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

/** OpenAI chat-completions wire format, used by OpenAI, DeepSeek, GLM, Kimi and OpenRouter. */
class OpenAiGateway(
    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.MINUTES)
        .writeTimeout(60, TimeUnit.SECONDS)
        .build(),
) : ModelGateway {

    override fun open(request: ModelRequest): Conversation = Chat(request)

    override suspend fun listModels(provider: Provider, baseUrl: String, apiKey: String): List<String> =
        withContext(Dispatchers.IO) {
            val req = Request.Builder().url(baseUrl.trimEnd('/') + "/models")
                .header("Authorization", "Bearer $apiKey").get().build()
            val (status, body) = execute(provider, req, apiKey)
            if (status !in 200..299) throw ProviderErrors.http(provider, status, errorMessage(body), apiKey)
            val root = parse(body) ?: throw ProviderException("${provider.label}: the model list was not JSON.")
            root.objects("data").mapNotNull { it.strOrNull("id") }.sorted()
        }

    private fun execute(provider: Provider, req: Request, apiKey: String): Pair<Int, String> = try {
        http.newCall(req).execute().use { it.code to (it.body?.string() ?: "") }
    } catch (e: IOException) {
        throw ProviderErrors.network(provider, e, apiKey)
    } catch (e: IllegalArgumentException) {
        throw ProviderException("${provider.label}: the base URL is not valid. Check it in Settings ▸ Model providers.")
    }

    private inner class Chat(private val request: ModelRequest) : Conversation {
        private val messages = ArrayList<JsonObject>().apply {
            add(JsonObject(mapOf("role" to JsonPrimitive("system"), "content" to JsonPrimitive(request.system))))
            add(JsonObject(mapOf("role" to JsonPrimitive("user"), "content" to JsonPrimitive(request.input))))
        }

        override suspend fun send(): ModelTurn = withContext(Dispatchers.IO) {
            var (status, body) = post()
            if (status == 400 && body.contains("reasoning_content") && stripReasoning()) {
                // Some providers refuse the field on replay: retry once without it.
                val again = post()
                status = again.first; body = again.second
            }
            if (status !in 200..299) throw ProviderErrors.http(request.provider, status, errorMessage(body), request.apiKey)
            val root = parse(body)
                ?: throw ProviderException("${request.provider.label}: the answer was not JSON.")
            val message = root.objects("choices").firstOrNull()?.obj("message")
                ?: throw ProviderException("${request.provider.label}: the answer had no message.")
            val toolCalls = message.objects("tool_calls")
            if (toolCalls.isEmpty()) return@withContext ModelTurn(contentText(message["content"]), emptyList(), Stop.END)
            messages += message // exactly as received, unknown fields included
            val calls = toolCalls.mapIndexed { i, call ->
                val fn = call.obj("function")
                val id = call.strOrNull("id") ?: "call_$i"
                val name = fn?.strOrNull("name").orEmpty()
                val raw = fn?.get("arguments")
                when (raw) {
                    is JsonObject -> ToolCall(id, name, raw)
                    else -> {
                        val text = (raw as? JsonPrimitive)?.content.orEmpty().ifBlank { "{}" }
                        try {
                            val parsed = Json.parseToJsonElement(text)
                            if (parsed is JsonObject) ToolCall(id, name, parsed)
                            else ToolCall(id, name, null, "The tool arguments must be a JSON object.")
                        } catch (e: Exception) {
                            ToolCall(id, name, null, "The tool arguments were not valid JSON: ${e.message?.take(200)}")
                        }
                    }
                }
            }
            ModelTurn(contentText(message["content"]), calls, Stop.TOOL_USE)
        }

        override fun addToolResults(results: List<ToolResult>) {
            results.forEach {
                messages += JsonObject(
                    mapOf(
                        "role" to JsonPrimitive("tool"),
                        "tool_call_id" to JsonPrimitive(it.id),
                        "content" to JsonPrimitive(it.content),
                    ),
                )
            }
        }

        private fun post(): Pair<Int, String> {
            val body = LinkedHashMap<String, JsonElement>()
            body["model"] = JsonPrimitive(request.model)
            body["messages"] = JsonArray(messages)
            if (request.tools.isNotEmpty()) {
                body["tools"] = JsonArray(request.tools.map {
                    JsonObject(
                        mapOf(
                            "type" to JsonPrimitive("function"),
                            "function" to JsonObject(
                                mapOf(
                                    "name" to JsonPrimitive(it.name),
                                    "description" to JsonPrimitive(it.description),
                                    "parameters" to it.schema,
                                ),
                            ),
                        ),
                    )
                })
            }
            val req = try {
                Request.Builder().url(request.baseUrl.trimEnd('/') + "/chat/completions")
                    .header("Authorization", "Bearer ${request.apiKey}")
                    .post(JsonObject(body).toString().toRequestBody(JSON))
                    .build()
            } catch (e: IllegalArgumentException) {
                throw ProviderException(
                    "${request.provider.label}: the base URL is not valid. Check it in Settings ▸ Model providers.",
                )
            }
            return execute(request.provider, req, request.apiKey)
        }

        /** Removes `reasoning_content` from earlier assistant messages. False when there was none. */
        private fun stripReasoning(): Boolean {
            var changed = false
            for (i in messages.indices) {
                val m = messages[i]
                if (m.strOrNull("role") == "assistant" && m.containsKey("reasoning_content")) {
                    messages[i] = JsonObject(m.filterKeys { it != "reasoning_content" })
                    changed = true
                }
            }
            return changed
        }
    }

    companion object {
        private val JSON = "application/json; charset=utf-8".toMediaType()

        fun parse(body: String): JsonObject? = runCatching { Json.parseToJsonElement(body) as? JsonObject }.getOrNull()

        /** `content` is normally a string; a few providers send an array of text parts. */
        fun contentText(content: JsonElement?): String = when (content) {
            null, is JsonNull -> ""
            is JsonPrimitive -> content.content
            is JsonArray -> content.mapNotNull { (it as? JsonObject)?.strOrNull("text") }.joinToString("\n\n")
            else -> content.toString()
        }

        /** The API's own error message from the usual shapes, else the start of the body. */
        fun errorMessage(body: String): String {
            val root = parse(body) ?: return body.trim().take(300)
            val error = root["error"]
            return when {
                error is JsonObject -> error.strOrNull("message") ?: error.toString().take(300)
                error is JsonPrimitive && error !is JsonNull -> error.content
                root.strOrNull("message") != null -> root.strOrNull("message")!!
                root.list("errors").isNotEmpty() -> root.list("errors").toString().take(300)
                else -> body.trim().take(300)
            }
        }
    }
}

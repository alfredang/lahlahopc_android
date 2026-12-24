package com.tertiaryinfotech.plannerapp.workforce

import com.tertiaryinfotech.plannerapp.workforce.engine.RunRecord
import com.tertiaryinfotech.plannerapp.workforce.engine.SecretStore
import com.tertiaryinfotech.plannerapp.workforce.engine.WebhookSender
import com.tertiaryinfotech.plannerapp.workforce.mcp.McpClient
import com.tertiaryinfotech.plannerapp.workforce.mcp.McpException
import com.tertiaryinfotech.plannerapp.workforce.model.Connector
import com.tertiaryinfotech.plannerapp.workforce.model.Team
import com.tertiaryinfotech.plannerapp.workforce.model.Webhook
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

class McpAndWebhookTest {
    private lateinit var server: MockWebServer
    @Before fun setUp() { server = MockWebServer().apply { start() } }
    @After fun tearDown() { server.shutdown() }

    // Spec section 10: connector "My  Notion!" + tool "search" → my_notion__search
    @Test fun mcpToolName() {
        assertEquals("my_notion__search", McpClient.toolName("My  Notion!", "search"))
        assertEquals("deepwiki__ask_question", McpClient.toolName("DeepWiki", "ask_question"))
        assertEquals(64, McpClient.toolName("A very long connector name that goes on and on", "and_a_long_tool_name_as_well_to_pass_64").length)
    }

    /** HMAC-SHA256 written out from RFC 2104 with MessageDigest only: independent of javax.crypto.Mac. */
    private fun hmacByHand(body: ByteArray, secret: ByteArray): String {
        fun sha(vararg parts: ByteArray) = MessageDigest.getInstance("SHA-256").also { d -> parts.forEach { d.update(it) } }.digest()
        val block = 64
        val key = (if (secret.size > block) sha(secret) else secret).copyOf(block)
        val inner = ByteArray(block) { (key[it].toInt() xor 0x36).toByte() }
        val outer = ByteArray(block) { (key[it].toInt() xor 0x5c).toByte() }
        return sha(outer, sha(inner, body)).joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }

    // Spec section 10: body {"a":1} with secret s3cret
    @Test fun webhookSignatureMatchesAnIndependentHmac() {
        val body = """{"a":1}""".toByteArray()
        val expected = "sha256=" + hmacByHand(body, "s3cret".toByteArray())
        val actual = WebhookSender.signature(body, "s3cret")
        assertEquals(expected, actual)
        assertTrue(Regex("^sha256=[0-9a-f]{64}$").matches(actual))
        assertFalse(actual == WebhookSender.signature("""{"a":2}""".toByteArray(), "s3cret"))
        assertFalse(actual == WebhookSender.signature(body, "other"))
    }

    /** The same value again from a known tool, when the machine has openssl. */
    @Test fun webhookSignatureMatchesOpenssl() {
        val out = try {
            val p = ProcessBuilder("openssl", "dgst", "-sha256", "-hmac", "s3cret").redirectErrorStream(true).start()
            p.outputStream.use { it.write("""{"a":1}""".toByteArray()) }
            assumeTrue(p.waitFor(10, TimeUnit.SECONDS) && p.exitValue() == 0)
            p.inputStream.bufferedReader().readText().trim()
        } catch (e: java.io.IOException) {
            assumeTrue("openssl is not installed", false); ""
        }
        val hex = Regex("[0-9a-f]{64}").find(out)?.value
        assumeTrue(hex != null)
        assertEquals("sha256=$hex", WebhookSender.signature("""{"a":1}""".toByteArray(), "s3cret"))
    }

    @Test fun webhookIsPostedSignedAndOnlyToAllowedAddresses() {
        assertTrue(WebhookSender.allowed("https://hooks.example.com/x"))
        assertTrue(WebhookSender.allowed("http://localhost:8765/hooks/1"))
        assertTrue(WebhookSender.allowed("http://127.0.0.1/x"))
        assertFalse(WebhookSender.allowed("http://example.com/x"))
        assertFalse(WebhookSender.allowed("http://localhost.evil.com/x"))
        assertFalse(WebhookSender.allowed("ftp://localhost/x"))

        val sender = WebhookSender()
        assertEquals(
            "Only https:// addresses are allowed (http://localhost for testing).",
            sender.send(Webhook(url = "http://example.com/x"), null, ByteArray(0)),
        )
        // MockWebServer listens on localhost over http, which the spec allows for testing
        val url = "http://localhost:${server.port}/hook"
        val body = """{"a":1}""".toByteArray()
        server.enqueue(MockResponse().setResponseCode(204))
        assertNull(sender.send(Webhook(url = url), "s3cret", body))
        val got = server.takeRequest()
        assertEquals("POST", got.method)
        assertEquals("""{"a":1}""", got.body.readUtf8())
        assertEquals("sha256=" + hmacByHand(body, "s3cret".toByteArray()), got.getHeader("X-LahLah-Signature"))
        assertTrue(got.getHeader("Content-Type")!!.startsWith("application/json"))
        // no secret: no signature header; a failure comes back as text
        server.enqueue(MockResponse().setResponseCode(500))
        assertEquals("HTTP 500", sender.send(Webhook(url = url), null, body))
        assertNull(server.takeRequest().getHeader("X-LahLah-Signature"))
    }

    @Test fun webhookOutputIsCutTo20000Characters() {
        val run = RunRecord("r1", null, "m1", "task", "in", output = "x".repeat(30_000), status = RunRecord.SUCCEEDED)
        val body = Json.parseToJsonElement(String(WebhookSender.payload("run.succeeded", "2026-12-24T09:30:00Z", agent("Atlas"), run))).jsonObject
        assertEquals(20_000, body.text("output").length)
    }

    private fun rpcResult(id: Long, result: String) = """{"jsonrpc":"2.0","id":$id,"result":$result}"""

    private fun mcpServer(expireFirstCall: Boolean = false): MutableList<RecordedRequest> {
        val seen = ArrayList<RecordedRequest>()
        var expired = !expireFirstCall
        var sessions = 0
        server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                seen += request
                val body = request.json()
                val method = body.text("method")
                val id = (body["id"] as? JsonPrimitive)?.content?.toLong() ?: -1
                return when (method) {
                    "initialize" -> MockResponse().setHeader("Content-Type", "application/json")
                        .setHeader("Mcp-Session-Id", "sess-${++sessions}")
                        .setBody(rpcResult(id, """{"protocolVersion":"2025-03-26","capabilities":{"tools":{}},"serverInfo":{"name":"stub","version":"1"}}"""))
                    "notifications/initialized" -> MockResponse().setResponseCode(202)
                    "tools/list" -> {
                        val cursor = (body["params"] as JsonObject)["cursor"]
                        if (cursor == null) {
                            // an event stream with a notification first, multi-line data, then our answer
                            MockResponse().setHeader("Content-Type", "text/event-stream").setBody(
                                "event: message\ndata: {\"jsonrpc\":\"2.0\",\"method\":\"notifications/progress\",\"params\":{}}\n\n" +
                                    "event: message\nid: 7\ndata: {\"jsonrpc\":\"2.0\",\"id\":$id,\n" +
                                    "data: \"result\":{\"tools\":[{\"name\":\"search\",\"description\":\"Search pages\",\"inputSchema\":{\"type\":\"object\",\"properties\":{\"q\":{\"type\":\"string\"}}}}],\"nextCursor\":\"page2\"}}\n\n",
                            )
                        } else {
                            MockResponse().setHeader("Content-Type", "application/json")
                                .setBody(rpcResult(id, """{"tools":[{"name":"fetch","inputSchema":{"type":"object"}}]}"""))
                        }
                    }
                    "tools/call" -> {
                        if (!expired) { expired = true; return MockResponse().setResponseCode(404) }
                        val name = (body["params"] as JsonObject).text("name")
                        if (name == "boom") MockResponse().setHeader("Content-Type", "application/json")
                            .setBody("""{"jsonrpc":"2.0","id":$id,"error":{"code":-32602,"message":"Unknown tool: boom"}}""")
                        else MockResponse().setHeader("Content-Type", "application/json").setBody(
                            rpcResult(id, """{"content":[{"type":"text","text":"line one"},{"type":"image","data":"…","mimeType":"image/png"},{"type":"text","text":"line two"}],"isError":${name == "fetch"}}"""),
                        )
                    }
                    else -> MockResponse().setResponseCode(400)
                }
            }
        }
        return seen
    }

    @Test fun mcpInitializeListAndCallOverStreamableHttp() {
        val seen = mcpServer()
        val session = McpClient("4.0").session(server.url("/mcp").toString(), "tok-123")
        session.initialize()
        val tools = session.listTools()
        assertEquals(listOf("search", "fetch"), tools.map { it.name })
        assertEquals("Search pages", tools[0].description)

        val init = seen[0]
        assertEquals("application/json, text/event-stream", init.getHeader("Accept"))
        assertTrue(init.getHeader("Content-Type")!!.startsWith("application/json"))
        assertEquals("Bearer tok-123", init.getHeader("Authorization"))
        assertNull(init.getHeader("Mcp-Session-Id"))
        val params = init.json()["params"]!!.jsonObject
        assertEquals("2025-06-18", params.text("protocolVersion"))
        assertEquals(JsonObject(emptyMap()), params["capabilities"])
        assertEquals("LahLah OPC", params["clientInfo"]!!.jsonObject.text("name"))
        assertEquals("4.0", params["clientInfo"]!!.jsonObject.text("version"))

        // the notification has no id; everything after initialize carries the session and the negotiated version
        assertEquals("notifications/initialized", seen[1].json().text("method"))
        assertFalse(seen[1].json().containsKey("id"))
        for (r in seen.drop(1)) {
            assertEquals("sess-1", r.getHeader("Mcp-Session-Id"))
            assertEquals("2025-03-26", r.getHeader("MCP-Protocol-Version"))
        }
        assertEquals("page2", seen[3].json()["params"]!!.jsonObject.text("cursor"))

        val ok = session.call("search", JsonObject(mapOf("q" to JsonPrimitive("otters"))))
        assertEquals("line one\n[image content]\nline two", ok.text)
        assertFalse(ok.isError)
        assertEquals("""{"name":"search","arguments":{"q":"otters"}}""", seen.last().json()["params"].toString())
        assertTrue(session.call("fetch", JsonObject(emptyMap())).isError)
        try {
            session.call("boom", JsonObject(emptyMap())); fail("expected an error")
        } catch (e: McpException) {
            assertEquals("Unknown tool: boom", e.message)
        }
    }

    @Test fun mcpStartsANewSessionOnceAfterA404() {
        val seen = mcpServer(expireFirstCall = true)
        val session = McpClient("4.0").session(server.url("/mcp").toString(), null)
        session.initialize()
        assertNull(seen[0].getHeader("Authorization"))
        val result = session.call("search", JsonObject(emptyMap()))
        assertEquals("line one\n[image content]\nline two", result.text)
        // initialize, initialized, call (404), initialize, initialized, call again
        assertEquals(
            listOf("initialize", "notifications/initialized", "tools/call", "initialize", "notifications/initialized", "tools/call"),
            seen.map { it.json().text("method") },
        )
        assertEquals("sess-1", seen[2].getHeader("Mcp-Session-Id"))
        assertEquals("sess-2", seen[5].getHeader("Mcp-Session-Id"))
    }

    @Test fun agentGetsConnectorToolsUnderTheSlugName() = runBlocking {
        val mcp = MockWebServer().apply { start() }
        try {
            val original = server
            server = mcp
            mcpServer()
            server = original
            val connector = Connector(name = "My  Notion!", url = mcp.url("/mcp").toString())
            val off = Connector(name = "Off", url = mcp.url("/mcp").toString(), enabled = false)
            val member = agent("Nova").copy(connectorIds = listOf(connector.id, off.id), builtinTools = emptyList())
            val h = Harness(server, Team(members = listOf(member), connectors = listOf(connector, off)))
            h.secrets.set(SecretStore.connectorToken(connector.id), "tok")
            server.enqueue(OpenAiScript.toolCall("my_notion__search", """{"q":"otters"}"""))
            server.enqueue(OpenAiScript.text("Found it."))

            val run = h.engine.run(member.id, "Search", "task")

            assertEquals(RunRecord.SUCCEEDED, run.status)
            assertEquals(listOf("my_notion__search", "my_notion__fetch"), server.takeRequest().json().toolNames())
            assertEquals("line one\n[image content]\nline two", server.takeRequest().json().messages().last().text("content"))
            assertEquals("my_notion__search", run.steps.single().title)
        } finally {
            mcp.shutdown()
        }
    }
}

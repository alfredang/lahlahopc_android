package com.tertiaryinfotech.plannerapp.workforce

import com.tertiaryinfotech.plannerapp.workforce.engine.Engine
import com.tertiaryinfotech.plannerapp.workforce.engine.RunRecord
import com.tertiaryinfotech.plannerapp.workforce.model.ModelRef
import com.tertiaryinfotech.plannerapp.workforce.model.Team
import com.tertiaryinfotech.plannerapp.workforce.provider.AnthropicGateway
import com.tertiaryinfotech.plannerapp.workforce.provider.OpenAiGateway
import com.tertiaryinfotech.plannerapp.workforce.provider.Provider
import com.tertiaryinfotech.plannerapp.workforce.provider.ProviderException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

/** The Claude path (official Anthropic Java SDK) against a local stub that speaks the Messages API. */
class AnthropicGatewayTest {
    private lateinit var server: MockWebServer
    @Before fun setUp() { server = MockWebServer().apply { start() } }
    @After fun tearDown() { server.shutdown() }

    private fun message(content: String, stop: String) = MockResponse().setHeader("Content-Type", "application/json").setBody(
        """{"id":"msg_1","type":"message","role":"assistant","model":"claude-opus-5-6","content":$content,
           "stop_reason":"$stop","stop_sequence":null,"usage":{"input_tokens":10,"output_tokens":5}}""",
    )

    private fun claude(model: String = "claude-opus-5-6", effort: String = "") =
        agent("Sol", "Analyst").copy(model = ModelRef("anthropic", model, effort))

    private val thinking = """{"type":"thinking","thinking":"","signature":"sig-abc123"}"""
    private val toolUse = """{"type":"tool_use","id":"toolu_1","name":"board_add","input":{"title":"Follow up","detail":"Call Sam"}}"""

    @Test fun toolLoopSendsTheSpecHeadersAndBody() = runBlocking {
        val member = claude(effort = "high")
        val h = Harness(server, Team(members = listOf(member)))
        server.enqueue(message("""[$thinking,{"type":"text","text":"Adding a card."},$toolUse]""", "tool_use"))
        server.enqueue(message("""[{"type":"text","text":"First part."},{"type":"text","text":"Second part."}]""", "end_turn"))

        val run = h.engine.run(member.id, "Remember to follow up", "task")

        assertEquals("", run.error)
        assertEquals(RunRecord.SUCCEEDED, run.status)
        assertEquals("First part.\n\nSecond part.", run.output)
        assertEquals("Follow up", h.teams.team.cards.single().title)

        val first = server.takeRequest()
        assertEquals("POST", first.method)
        assertEquals("/v1/messages", first.path)
        // Anthropic Java SDK 3.27.0 sends the API key as a bearer credential (it drops X-Api-Key itself).
        assertEquals("Bearer $TEST_KEY", first.getHeader("Authorization"))
        assertEquals("2026-10-21", first.getHeader("anthropic-version"))
        assertEquals("server-side-fallback-2026-07-01", first.getHeader("anthropic-beta"))
        assertTrue(first.getHeader("content-type")!!.startsWith("application/json"))
        val body = first.json()
        assertEquals("claude-opus-5-6", body.text("model"))
        assertEquals(JsonPrimitive(16000), body["max_tokens"])
        assertEquals(JsonPrimitive("default"), body["fallbacks"])
        assertEquals(Json.parseToJsonElement("""{"effort":"high"}"""), body["output_config"])
        assertTrue(body.text("system").startsWith("You are Sol, Analyst."))
        for (banned in listOf("temperature", "top_p", "top_k", "thinking", "tool_choice", "stream")) {
            assertFalse("$banned must not be sent", body.containsKey(banned))
        }
        val tools = body["tools"]!!.jsonArray.map { it.jsonObject }
        assertEquals(listOf("board_list", "board_add", "board_update", "planner_list", "planner_add"), tools.map { it.text("name") })
        assertEquals(setOf("name", "description", "input_schema"), tools[0].keys)
        assertEquals(Engine.BOARD_ADD.schema, tools[1]["input_schema"])
        assertEquals(
            Json.parseToJsonElement("""[{"role":"user","content":"Remember to follow up"}]"""),
            body["messages"],
        )

        // second call: the assistant content goes back unchanged (thinking block and signature included),
        // then ONE user message with one tool_result per call
        val messages = server.takeRequest().json()["messages"]!!.jsonArray.map { it.jsonObject }
        assertEquals(3, messages.size)
        assertEquals("assistant", messages[1].text("role"))
        val echoed = messages[1]["content"]!!.jsonArray.map { it.jsonObject }
        assertEquals(listOf("thinking", "text", "tool_use"), echoed.map { it.text("type") })
        assertEquals("sig-abc123", echoed[0].text("signature"))
        assertEquals("", echoed[0].text("thinking"))
        assertEquals("Adding a card.", echoed[1].text("text"))
        assertEquals("toolu_1", echoed[2].text("id"))
        assertEquals(Json.parseToJsonElement("""{"title":"Follow up","detail":"Call Sam"}"""), echoed[2]["input"])
        assertEquals("user", messages[2].text("role"))
        val result = messages[2]["content"]!!.jsonArray.single().jsonObject
        assertEquals("tool_result", result.text("type"))
        assertEquals("toolu_1", result.text("tool_use_id"))
        assertEquals("Added card ${h.teams.team.cards.single().id8}.", result.text("content"))
        assertEquals(JsonPrimitive(false), result["is_error"])
    }

    @Test fun noEffortNoFallbackForOtherModelsAndToolErrorsAreFlagged() = runBlocking {
        val member = claude(model = "claude-haiku-5-5")
        val h = Harness(server, Team(members = listOf(member)))
        server.enqueue(message("""[{"type":"tool_use","id":"toolu_9","name":"board_update","input":{"card":"nope","status":"review"}}]""", "tool_use"))
        server.enqueue(message("""[{"type":"text","text":"ok"}]""", "end_turn"))

        h.engine.run(member.id, "x", "task")

        val first = server.takeRequest()
        assertNull(first.getHeader("anthropic-beta"))
        assertFalse(first.json().containsKey("fallbacks"))
        assertFalse(first.json().containsKey("output_config"))
        val result = server.takeRequest().json()["messages"]!!.jsonArray[2].jsonObject["content"]!!.jsonArray.single().jsonObject
        assertEquals(JsonPrimitive(true), result["is_error"])
        assertTrue(result.text("content").startsWith("No card with the id"))
    }

    @Test fun stopReasons() = runBlocking {
        val member = claude()
        val h = Harness(server, Team(members = listOf(member)))
        server.enqueue(message("[]", "refusal"))
        val refused = h.engine.run(member.id, "x", "task")
        assertEquals(RunRecord.FAILED, refused.status)
        assertEquals("The model declined this request.", refused.error)

        server.enqueue(message("""[{"type":"text","text":"Once upon a"}]""", "max_tokens"))
        assertEquals("Once upon a\n\n(cut off at the length limit)", h.engine.run(member.id, "x", "task").output)

        server.enqueue(message("""[{"type":"text","text":"Stopped."}]""", "stop_sequence"))
        assertEquals("Stopped.", h.engine.run(member.id, "x", "task").output)

        server.enqueue(message("""[{"type":"text","text":"Odd."}]""", "some_future_reason"))
        val odd = h.engine.run(member.id, "x", "task")
        assertEquals(RunRecord.SUCCEEDED, odd.status)
        assertEquals("Odd.", odd.output)
    }

    // (f) for the Claude path
    @Test fun a401FailsWithTheSettingsHintAndNoKey() = runBlocking {
        val member = claude()
        val h = Harness(server, Team(members = listOf(member)))
        server.enqueue(
            MockResponse().setResponseCode(401).setHeader("Content-Type", "application/json")
                .setBody("""{"type":"error","error":{"type":"authentication_error","message":"invalid x-api-key"}}"""),
        )
        val run = h.engine.run(member.id, "x", "task")
        assertEquals(RunRecord.FAILED, run.status)
        assertEquals("Claude 401: invalid x-api-key Check the API key in Settings ▸ Model providers.", run.error)
        assertFalse(run.toString().contains(TEST_KEY))
        assertEquals(1, server.requestCount)
    }

    @Test fun loadModels() = runBlocking {
        server.enqueue(
            MockResponse().setHeader("Content-Type", "application/json").setBody(
                """{"data":[{"type":"model","id":"claude-sonnet-5-6","display_name":"Claude Sonnet 5.6","created_at":"2026-01-01T00:00:00Z"},
                   {"type":"model","id":"claude-haiku-5-5","display_name":"Claude Haiku 5.5","created_at":"2026-01-01T00:00:00Z"}],
                   "has_more":false,"first_id":"claude-sonnet-5-6","last_id":"claude-haiku-5-5"}""",
            ),
        )
        val ids = AnthropicGateway().listModels(Provider.ANTHROPIC, server.url("/").toString(), TEST_KEY)
        assertEquals(listOf("claude-haiku-5-5", "claude-sonnet-5-6"), ids)
        val got = server.takeRequest()
        assertTrue(got.path!!.startsWith("/v1/models"))
        assertEquals("Bearer $TEST_KEY", got.getHeader("Authorization"))
        assertEquals("2026-10-21", got.getHeader("anthropic-version"))

        // OpenAI-compatible providers: GET <base>/models with the key, data[].id sorted
        server.enqueue(MockResponse().setBody("""{"object":"list","data":[{"id":"zeta"},{"id":"alpha"},{"id":"mid"}]}"""))
        assertEquals(listOf("alpha", "mid", "zeta"), OpenAiGateway().listModels(Provider.DEEPSEEK, server.url("/v1").toString(), TEST_KEY))
        val listed = server.takeRequest()
        assertEquals("/v1/models", listed.path)
        assertEquals("Bearer $TEST_KEY", listed.getHeader("Authorization"))

        server.enqueue(MockResponse().setResponseCode(403).setBody("""{"error":{"message":"forbidden"}}"""))
        try {
            OpenAiGateway().listModels(Provider.KIMI, server.url("/v1").toString(), TEST_KEY); fail("expected an error")
        } catch (e: ProviderException) {
            assertEquals("Kimi 403: forbidden Check the API key in Settings ▸ Model providers.", e.message)
        }
    }

    @Test fun providerTable() {
        assertEquals(listOf("anthropic", "openai", "deepseek", "glm", "kimi", "openrouter"), Provider.entries.map { it.id })
        assertEquals(listOf("Claude", "OpenAI", "DeepSeek", "GLM", "Kimi", "OpenRouter"), Provider.entries.map { it.label })
        assertEquals("https://api.anthropic.com", Provider.ANTHROPIC.defaultBaseUrl)
        assertEquals("https://api.openai.com/v1", Provider.OPENAI.defaultBaseUrl)
        assertEquals("https://api.deepseek.com/v1", Provider.DEEPSEEK.defaultBaseUrl)
        assertEquals("https://api.z.ai/api/paas/v4", Provider.GLM.defaultBaseUrl)
        assertEquals("https://open.bigmodel.cn/api/paas/v4", Provider.GLM.chinaBaseUrl)
        assertEquals("https://api.moonshot.ai/v1", Provider.KIMI.defaultBaseUrl)
        assertEquals("https://api.moonshot.cn/v1", Provider.KIMI.chinaBaseUrl)
        assertEquals("https://openrouter.ai/api/v1", Provider.OPENROUTER.defaultBaseUrl)
    }
}

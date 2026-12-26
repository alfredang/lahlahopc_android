package com.tertiaryinfotech.plannerapp.workforce

import com.tertiaryinfotech.plannerapp.workforce.engine.Engine
import com.tertiaryinfotech.plannerapp.workforce.engine.MemoryDeviceSettings
import com.tertiaryinfotech.plannerapp.workforce.engine.MemorySecretStore
import com.tertiaryinfotech.plannerapp.workforce.engine.PlanEntry
import com.tertiaryinfotech.plannerapp.workforce.engine.PlannerPort
import com.tertiaryinfotech.plannerapp.workforce.engine.RunStore
import com.tertiaryinfotech.plannerapp.workforce.engine.SecretStore
import com.tertiaryinfotech.plannerapp.workforce.engine.TeamStore
import com.tertiaryinfotech.plannerapp.workforce.engine.WebhookSender
import com.tertiaryinfotech.plannerapp.workforce.mcp.McpClient
import com.tertiaryinfotech.plannerapp.workforce.model.Member
import com.tertiaryinfotech.plannerapp.workforce.model.ModelRef
import com.tertiaryinfotech.plannerapp.workforce.model.Team
import com.tertiaryinfotech.plannerapp.workforce.provider.DefaultModelGateway
import com.tertiaryinfotech.plannerapp.workforce.provider.Provider
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import java.time.Instant
import java.time.ZoneId

const val TEST_KEY = "sk-test-SECRET-do-not-leak-1234567890"

class FakePlanner(val items: MutableList<PlanEntry> = ArrayList()) : PlannerPort {
    override suspend fun active(): List<PlanEntry> = items.toList()
    override suspend fun add(entry: PlanEntry) { items += entry }
    override suspend fun projects(): List<String> = items.mapNotNull { it.project }.distinct()
}

/** Answers in the OpenAI chat-completions format, as the fake provider scripts them. */
object OpenAiScript {
    fun text(content: String, extra: Map<String, JsonElement> = emptyMap()): MockResponse =
        message(JsonObject(mapOf("role" to JsonPrimitive("assistant"), "content" to JsonPrimitive(content)) + extra))

    fun toolCallMessage(name: String, arguments: String, id: String = "call_1", extra: Map<String, JsonElement> = emptyMap()) =
        JsonObject(
            mapOf(
                "role" to JsonPrimitive("assistant"),
                "content" to JsonNull,
                "tool_calls" to JsonArray(
                    listOf(
                        JsonObject(
                            mapOf(
                                "id" to JsonPrimitive(id),
                                "type" to JsonPrimitive("function"),
                                "function" to JsonObject(mapOf("name" to JsonPrimitive(name), "arguments" to JsonPrimitive(arguments))),
                            ),
                        ),
                    ),
                ),
            ) + extra,
        )

    fun toolCall(name: String, arguments: String, id: String = "call_1", extra: Map<String, JsonElement> = emptyMap()) =
        message(toolCallMessage(name, arguments, id, extra))

    fun message(message: JsonObject): MockResponse = MockResponse().setHeader("Content-Type", "application/json").setBody(
        JsonObject(mapOf("choices" to JsonArray(listOf(JsonObject(mapOf("index" to JsonPrimitive(0), "message" to message)))))).toString(),
    )
}

fun RecordedRequest.json(): JsonObject = Json.parseToJsonElement(body.clone().readUtf8()).jsonObject
fun JsonObject.messages(): List<JsonObject> = this["messages"]!!.jsonArray.map { it.jsonObject }
fun JsonObject.toolNames(): List<String> =
    (this["tools"] as? JsonArray)?.map { (it.jsonObject["function"]!!.jsonObject["name"] as JsonPrimitive).content } ?: emptyList()
fun JsonObject.text(key: String): String = (this[key] as JsonPrimitive).content

/** An engine wired to a fake provider at `server`: every agent uses the OpenAI wire format against it. */
class Harness(val server: MockWebServer, team: Team, consent: Boolean = true, withKey: Boolean = true) {
    val teams = TeamStore(team)
    val runs = RunStore()
    val settings = MemoryDeviceSettings(consent = consent, runOnThisDevice = true)
    val secrets: SecretStore = MemorySecretStore()
    val planner = FakePlanner()
    var now: Instant = Instant.parse("2026-12-24T01:30:00Z")
    val webhookCalls = ArrayList<Triple<String, String?, ByteArray>>()
    val engine: Engine

    init {
        for (p in Provider.entries) settings.setBaseUrlOverride(p, server.url(if (p == Provider.ANTHROPIC) "/" else "/v1").toString())
        if (withKey) for (p in Provider.entries) secrets.set(SecretStore.providerKey(p.id), TEST_KEY)
        engine = Engine(
            teams, runs, settings, secrets, DefaultModelGateway(), McpClient("4.0-test"), planner,
            object : WebhookSender() {
                override fun send(hook: com.tertiaryinfotech.plannerapp.workforce.model.Webhook, secret: String?, body: ByteArray): String? {
                    webhookCalls += Triple(hook.url, secret, body)
                    return if (hook.url.contains("fail")) "HTTP 500" else null
                }
            },
            clock = { now }, zone = { ZoneId.of("Asia/Singapore") },
        )
    }
}

fun agent(name: String, role: String = "", managerId: String? = null, provider: String = "openai", model: String = "test-model") =
    Member(name = name, role = role, managerId = managerId, model = ModelRef(provider, model, ""))

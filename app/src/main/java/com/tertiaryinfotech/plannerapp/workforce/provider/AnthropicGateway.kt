package com.tertiaryinfotech.plannerapp.workforce.provider

import com.anthropic.client.AnthropicClient
import com.anthropic.client.okhttp.AnthropicOkHttpClient
import com.anthropic.core.JsonValue
import com.anthropic.errors.AnthropicIoException
import com.anthropic.errors.AnthropicServiceException
import com.anthropic.models.messages.ContentBlockParam
import com.anthropic.models.messages.Message
import com.anthropic.models.messages.MessageCreateParams
import com.anthropic.models.messages.OutputConfig
import com.anthropic.models.messages.StopReason
import com.anthropic.models.messages.Tool
import com.anthropic.models.messages.ToolResultBlockParam
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull

/**
 * Claude through the official Anthropic Java SDK (Messages API, manual tool loop).
 * The SDK supplies the transport, the auth and version headers, retries and the typed messages.
 */
class AnthropicGateway : ModelGateway {
    private val clients = HashMap<String, AnthropicClient>()

    private fun client(baseUrl: String, apiKey: String): AnthropicClient = synchronized(clients) {
        clients.getOrPut("$baseUrl\n$apiKey") {
            AnthropicOkHttpClient.builder().apiKey(apiKey).baseUrl(baseUrl.trimEnd('/')).build()
        }
    }

    override fun open(request: ModelRequest): Conversation = Chat(request)

    override suspend fun listModels(provider: Provider, baseUrl: String, apiKey: String): List<String> =
        withContext(Dispatchers.IO) {
            guarded(provider, apiKey) {
                client(baseUrl, apiKey).models().list().autoPager().asSequence().map { it.id() }.take(500).toList().sorted()
            }
        }

    private inner class Chat(private val request: ModelRequest) : Conversation {
        private var params: MessageCreateParams = build()

        private fun build(): MessageCreateParams {
            val b = MessageCreateParams.builder()
                .model(request.model)
                .maxTokens(ClaudeModels.MAX_TOKENS)
                .system(request.system)
                .addUserMessage(request.input)
            request.tools.forEach {
                b.addTool(
                    Tool.builder().name(it.name).description(it.description)
                        .inputSchema(JsonValue.from(plain(it.schema))).build(),
                )
            }
            if (request.effort.isNotBlank()) {
                b.outputConfig(OutputConfig.builder().effort(OutputConfig.Effort.of(request.effort)).build())
            }
            if (request.model in ClaudeModels.WITH_FALLBACK) {
                b.putAdditionalHeader("anthropic-beta", ClaudeModels.FALLBACK_BETA)
                b.putAdditionalBodyProperty("fallbacks", JsonValue.from("default"))
            }
            return b.build()
        }

        override suspend fun send(): ModelTurn = withContext(Dispatchers.IO) {
            val message = guarded(request.provider, request.apiKey) {
                client(request.baseUrl, request.apiKey).messages().create(params)
            }
            val text = message.content().mapNotNull { it.text().orElse(null)?.text() }
                .filter { it.isNotEmpty() }.joinToString("\n\n")
            val stop = message.stopReason().orElse(null)
            when (stop) {
                StopReason.TOOL_USE -> {
                    // The response's content goes back unchanged (thinking blocks included).
                    params = params.toBuilder().addMessage(message).build()
                    val calls = message.content().mapNotNull { it.toolUse().orElse(null) }.map {
                        val input = runCatching { toJson(it._input().convert(Any::class.java)) as? JsonObject }.getOrNull()
                        if (input != null) ToolCall(it.id(), it.name(), input)
                        else ToolCall(it.id(), it.name(), null, "The tool input was not a JSON object.")
                    }
                    ModelTurn(text, calls, Stop.TOOL_USE)
                }
                StopReason.REFUSAL -> ModelTurn(text, emptyList(), Stop.REFUSAL)
                StopReason.MAX_TOKENS -> ModelTurn(text, emptyList(), Stop.MAX_TOKENS)
                else -> ModelTurn(text, emptyList(), Stop.END)
            }
        }

        /** One user message holding one tool_result per call. */
        override fun addToolResults(results: List<ToolResult>) {
            val blocks = results.map {
                ContentBlockParam.ofToolResult(
                    ToolResultBlockParam.builder().toolUseId(it.id).content(it.content).isError(it.isError).build(),
                )
            }
            params = params.toBuilder().addUserMessageOfContentBlockParams(blocks).build()
        }
    }

    private inline fun <T> guarded(provider: Provider, apiKey: String, block: () -> T): T = try {
        block()
    } catch (e: AnthropicServiceException) {
        val message = e.apiMessage().orElse(null) ?: e.message ?: "request failed"
        throw ProviderErrors.http(provider, e.statusCode(), message, apiKey)
    } catch (e: AnthropicIoException) {
        throw ProviderErrors.network(provider, e.cause ?: e, apiKey)
    } catch (e: ProviderException) {
        throw e
    } catch (e: Exception) {
        throw ProviderException("${provider.label}: ${ProviderErrors.scrub(e.message ?: e.javaClass.simpleName, apiKey)}")
    }

    companion object {
        /** kotlinx JSON → plain maps and lists, which the SDK's JsonValue accepts. */
        fun plain(e: JsonElement): Any? = when (e) {
            is JsonNull -> null
            is JsonPrimitive -> if (e.isString) e.content else e.booleanOrNull ?: e.longOrNull ?: e.doubleOrNull ?: e.content
            is JsonArray -> e.map { plain(it) }
            is JsonObject -> LinkedHashMap<String, Any?>().also { m -> e.forEach { (k, v) -> m[k] = plain(v) } }
        }

        fun toJson(v: Any?): JsonElement = when (v) {
            null -> JsonNull
            is String -> JsonPrimitive(v)
            is Boolean -> JsonPrimitive(v)
            is Number -> JsonPrimitive(v)
            is Map<*, *> -> JsonObject(LinkedHashMap<String, JsonElement>().also { m ->
                v.forEach { (k, x) -> m[k.toString()] = toJson(x) }
            })
            is Iterable<*> -> JsonArray(v.map { toJson(it) })
            else -> JsonPrimitive(v.toString())
        }
    }
}

package com.tertiaryinfotech.plannerapp.workforce.provider

import kotlinx.serialization.json.JsonObject

enum class Wire { ANTHROPIC, OPENAI }

/** The model providers of the shared spec. Only Claude has built-in model ids; the rest are loaded or typed. */
enum class Provider(
    val id: String,
    val label: String,
    val wire: Wire,
    val defaultBaseUrl: String,
    val chinaBaseUrl: String? = null,
) {
    ANTHROPIC("anthropic", "Claude", Wire.ANTHROPIC, "https://api.anthropic.com"),
    OPENAI("openai", "OpenAI", Wire.OPENAI, "https://api.openai.com/v1"),
    DEEPSEEK("deepseek", "DeepSeek", Wire.OPENAI, "https://api.deepseek.com/v1"),
    GLM("glm", "GLM", Wire.OPENAI, "https://api.z.ai/api/paas/v4", "https://open.bigmodel.cn/api/paas/v4"),
    KIMI("kimi", "Kimi", Wire.OPENAI, "https://api.moonshot.ai/v1", "https://api.moonshot.cn/v1"),
    OPENROUTER("openrouter", "OpenRouter", Wire.OPENAI, "https://openrouter.ai/api/v1");

    companion object {
        fun of(id: String): Provider? = entries.firstOrNull { it.id == id }
    }
}

object ClaudeModels {
    /** Claude's built-in choices. The first is the default. */
    val CHOICES = listOf("claude-opus-5-6", "claude-sonnet-5-6", "claude-haiku-5-5", "claude-fable-5-2")
    const val DEFAULT = "claude-opus-5-6"
    val EFFORTS = listOf("", "low", "medium", "high", "xhigh", "max")

    /** Models that get the server-side fallback beta and `"fallbacks":"default"`. */
    val WITH_FALLBACK = setOf(
        "claude-fable-5-2", "claude-fable-5-1", "claude-opus-5-6", "claude-opus-5-5", "claude-opus-5",
        "claude-sonnet-5-6", "claude-sonnet-5-5",
    )
    const val FALLBACK_BETA = "server-side-fallback-2026-07-01"
    const val API_VERSION = "2026-10-21"
    const val MAX_TOKENS = 16000L
}

data class ToolSpec(val name: String, val description: String, val schema: JsonObject)

/** A tool call from the model. `input` is null when the arguments could not be parsed. */
data class ToolCall(val id: String, val name: String, val input: JsonObject?, val inputError: String? = null)

data class ToolResult(val id: String, val content: String, val isError: Boolean)

enum class Stop { END, TOOL_USE, REFUSAL, MAX_TOKENS }

data class ModelTurn(val text: String, val calls: List<ToolCall>, val stop: Stop)

data class ModelRequest(
    val provider: Provider,
    val baseUrl: String,
    val apiKey: String,
    val model: String,
    val effort: String,
    val system: String,
    val tools: List<ToolSpec>,
    val input: String,
)

/** One conversation with a model: call, hand back tool results, call again. */
interface Conversation {
    /** One model call. The assistant's message is kept in the history exactly as it was received. */
    suspend fun send(): ModelTurn

    fun addToolResults(results: List<ToolResult>)
}

interface ModelGateway {
    fun open(request: ModelRequest): Conversation
    suspend fun listModels(provider: Provider, baseUrl: String, apiKey: String): List<String>
}

/** A failed model call, already worded for the user. Never contains the key. */
class ProviderException(message: String) : Exception(message)

object ProviderErrors {
    const val KEY_HINT = "Check the API key in Settings ▸ Model providers."

    fun noKey(provider: Provider) = "Add a ${provider.label} API key in Settings ▸ Model providers."

    fun http(provider: Provider, status: Int, apiMessage: String, apiKey: String): ProviderException {
        var text = "${provider.label} $status: ${scrub(apiMessage.ifBlank { "request failed" }, apiKey)}"
        if (status == 401 || status == 403) text += " $KEY_HINT"
        return ProviderException(text)
    }

    fun network(provider: Provider, e: Throwable, apiKey: String) = ProviderException(
        "${provider.label}: could not reach the API (${scrub(e.message ?: e.javaClass.simpleName, apiKey)}).",
    )

    fun scrub(text: String, apiKey: String): String =
        (if (apiKey.length >= 4) text.replace(apiKey, "[key]") else text).take(600)
}

/** Routes to the Anthropic SDK or the OpenAI-compatible client by the provider's wire format. */
class DefaultModelGateway(
    private val anthropic: ModelGateway = AnthropicGateway(),
    private val openAi: ModelGateway = OpenAiGateway(),
) : ModelGateway {
    private fun pick(p: Provider) = if (p.wire == Wire.ANTHROPIC) anthropic else openAi
    override fun open(request: ModelRequest): Conversation = pick(request.provider).open(request)
    override suspend fun listModels(provider: Provider, baseUrl: String, apiKey: String): List<String> =
        pick(provider).listModels(provider, baseUrl, apiKey)
}

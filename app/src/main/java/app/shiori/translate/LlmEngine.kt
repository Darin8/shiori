package app.shiori.translate

/**
 * LLM runtime: an OpenAI-compatible server today, on-device MNN-LLM (as in
 * PlayTranslate) later. Implementations apply the model's chat template.
 */
interface LlmBackend {
    val isLoaded: Boolean

    /** Streams tokens to [onToken] and returns the full completion. */
    suspend fun generate(
        messages: List<ChatMessage>,
        params: GenerationParams = GenerationParams(),
        onToken: (String) -> Unit = {},
    ): String
}

data class ChatMessage(val role: Role, val content: String) {
    enum class Role { SYSTEM, USER, ASSISTANT }
}

data class GenerationParams(
    val maxNewTokens: Int = 256,
    /** Translation wants near-greedy decoding. */
    val temperature: Float = 0.1f,
    val topP: Float = 0.9f,
)

class LlmTranslator(
    override val id: String,
    override val displayName: String,
    private val backend: LlmBackend,
    private val languages: Set<String>,
    private val style: PromptStyle = PromptStyle.GENERAL,
    private val params: GenerationParams = GenerationParams(),
    override val kind: EngineKind = EngineKind.LOCAL_LLM,
) : Translator {
    override fun isAvailable() = backend.isLoaded
    override fun supports(pair: LanguagePair) = pair.source in languages && pair.target in languages && pair.source != pair.target

    override suspend fun translate(request: TranslationRequest): String {
        val messages = TranslationPrompt.build(request, style)
        val maxTokens = (request.text.length * 4).coerceIn(32, params.maxNewTokens)
        return TranslationPrompt.clean(backend.generate(messages, params.copy(maxNewTokens = maxTokens)), request.text)
    }
}

package app.shiori.translate

/** BCP-47-ish language codes ("ja", "en", "zh-Hans"). */
data class LanguagePair(val source: String, val target: String) {
    override fun toString() = "$source→$target"
}

enum class EngineKind {
    /** Small on-device neural MT (Bergamot / Firefox Translations via slimt). Fast, offline, literal. */
    LOCAL_NMT,
    /** On-device LLM (MNN runtime: Hy-MT, Qwen, Gemma). Slower, offline. */
    LOCAL_LLM,
    /** A server the user points at: llama.cpp / LM Studio / Ollama on their PC, or a hosted API. Opt-in only. */
    SERVER,
}

data class TranslationRequest(
    val text: String,
    val pair: LanguagePair,
    /** Recent translations (oldest first), sent to server LLMs as context. On-device models get none (prefill cost). */
    val history: List<ContextRing.Pair> = emptyList(),
    /**
     * Source-language text that comes before [text] in the book, for reference only (never translated). Set by the
     * reader; the server LLM and Gemma 4 E2B use it, Hy-MT2 (measured no gain, slower) and Firefox Translations ignore it. Empty for games.
     */
    val context: String = "",
    /** Fixed renderings for names and terms, e.g. "ルフィ" → "Luffy". */
    val glossary: Map<String, String> = emptyMap(),
)

data class TranslationResult(
    val text: String,
    val engineId: String,
    val elapsedMs: Long,
    val fromCache: Boolean = false,
)

interface Translator {
    val id: String
    val displayName: String
    val kind: EngineKind

    /** False when model files are missing, the device can't run it, or an API key is unset. */
    fun isAvailable(): Boolean

    fun supports(pair: LanguagePair): Boolean

    /** May be slow; call off the main thread. Throws on failure. */
    suspend fun translate(request: TranslationRequest): String
}

class TranslationException(message: String, cause: Throwable? = null) : Exception(message, cause)

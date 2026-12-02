package app.shiori.translate

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Picks an engine for each request and falls back down the preference list on
 * failure. Results are cached, because players and readers re-request the same
 * line constantly (seeking, re-opening a popup).
 *
 * A game's history is deliberately not part of the cache key: the same line with
 * slightly different history should still hit the cache. A reader's book
 * [TranslationRequest.context] is: it is fixed for a sentence, and a sentence
 * translated with it differs from one translated without.
 */
class TranslationService(
    translators: List<Translator>,
    cacheSize: Int = 512,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val lock = Mutex()
    private var engines: List<Translator> = translators
    private val cache = object : LinkedHashMap<CacheKey, TranslationResult>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<CacheKey, TranslationResult>) = size > cacheSize
    }

    private data class CacheKey(val text: String, val pair: LanguagePair, val engineId: String, val context: String)

    /** Engines in preference order. Update when the user reorders them or installs a model. */
    suspend fun setPreferences(translators: List<Translator>) = lock.withLock { engines = translators }

    suspend fun available(pair: LanguagePair): List<Translator> =
        lock.withLock { engines }.filter { it.supports(pair) && it.isAvailable() }

    /**
     * Translates with the first available engine that supports the pair.
     * [preferredId] bumps one engine to the front for this call (e.g. "retranslate with LLM").
     */
    suspend fun translate(request: TranslationRequest, preferredId: String? = null): TranslationResult {
        val text = request.text.trim()
        if (text.isEmpty()) return TranslationResult("", "none", 0)

        val candidates = available(request.pair).let { list ->
            val preferred = list.firstOrNull { it.id == preferredId }
            if (preferred == null) list else listOf(preferred) + (list - preferred)
        }
        if (candidates.isEmpty()) {
            throw TranslationException("No translation engine installed for ${request.pair}")
        }

        val errors = mutableListOf<Throwable>()
        for (engine in candidates) {
            val key = CacheKey(text, request.pair, engine.id, request.context.trim())
            lock.withLock { cache[key] }?.let { return it.copy(fromCache = true) }
            val start = clock()
            try {
                val out = engine.translate(request.copy(text = text)).trim()
                if (out.isEmpty()) throw TranslationException("${engine.displayName} returned nothing")
                val result = TranslationResult(out, engine.id, clock() - start)
                lock.withLock { cache[key] = result }
                return result
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                errors += e
            }
        }
        throw TranslationException(
            "All engines failed: " + errors.joinToString("; ") { it.message ?: it::class.simpleName.orEmpty() },
            errors.firstOrNull(),
        )
    }

    suspend fun clearCache() = lock.withLock { cache.clear() }
}

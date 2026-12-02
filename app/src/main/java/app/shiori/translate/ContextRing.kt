package app.shiori.translate

/**
 * Recent source → translation pairs, sent to LLM engines as context. Ported from PlayTranslate's ContextRing
 * (translationlog/ContextRing.kt, GPL-3.0) with its caps: the last [MAX_PAIRS] pairs, at most [MAX_CHARS] of block,
 * none older than [MAX_AGE_MS], same language pair only; a single over-budget pair is skipped. In memory only, and
 * cleared when a session ends so context never leaks into the next game.
 */
class ContextRing(private val clock: () -> Long = System::currentTimeMillis) {
    data class Pair(val source: String, val translation: String, val atMs: Long, val sourceLang: String, val targetLang: String)

    private val lock = Any()
    @Volatile private var pairs: List<Pair> = emptyList()

    /** Records a translation; re-tapping the newest line doesn't add it twice. */
    fun push(source: String, translation: String, sourceLang: String, targetLang: String) = synchronized(lock) {
        val last = pairs.lastOrNull()
        if (last != null && last.source == source && last.targetLang == targetLang) {
            pairs = pairs.dropLast(1) + last.copy(translation = translation, atMs = clock())
            return@synchronized
        }
        pairs = (pairs + Pair(source, translation, clock(), sourceLang, targetLang)).takeLast(RING_CAP)
    }

    fun clear() = synchronized(lock) { pairs = emptyList() }

    /** Pairs eligible as context for translating [exclude] (never the line itself), oldest first. */
    fun recent(sourceLang: String, targetLang: String, exclude: String? = null): List<Pair> {
        val now = clock()
        val eligible = pairs.filter {
            it.sourceLang == sourceLang && it.targetLang == targetLang && now - it.atMs <= MAX_AGE_MS && it.source != exclude
        }.takeLast(MAX_PAIRS)
        val out = ArrayList<Pair>()
        var chars = HEADER.length
        // Newest first for the budget, then back to chronological order.
        for (p in eligible.asReversed()) {
            val len = line(p).length
            if (chars + len > MAX_CHARS) continue
            chars += len
            out += p
        }
        return out.asReversed()
    }

    companion object {
        const val MAX_PAIRS = 3
        const val MAX_CHARS = 600
        const val MAX_AGE_MS = 3L * 60 * 1000
        private const val RING_CAP = 8
        const val HEADER = "Recent dialogue lines, for context only:\n"

        fun line(p: Pair) = "- ${p.source} → ${p.translation}\n"

        /** The prompt block: "" when nothing qualifies, else [HEADER] + one line per pair + a blank line. */
        fun block(pairs: List<Pair>): String = if (pairs.isEmpty()) "" else HEADER + pairs.joinToString("") { line(it) } + "\n"
    }
}

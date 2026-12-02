package app.shiori.layout

/**
 * The sentence around a character, for running text (the EPUB reader): there the unit of translation is the
 * sentence you tapped in, not the paragraph. Sentences end at 。！？!? and …, plus any closing quotes or brackets right
 * after; a line break ends one too. Leading quotes/brackets stay with the sentence they open.
 */
object Sentences {
    private val TERMINAL = "。．！？!?…‥".toSet()
    private val CLOSERS = "」』）】〕》〉)]}”’\"'".toSet()

    /** [start, end) of the sentence containing [index] in [text]. */
    fun rangeAround(text: String, index: Int): IntRange {
        if (text.isEmpty()) return IntRange.EMPTY
        val i = index.coerceIn(0, text.length - 1)
        var start = i
        while (start > 0) {
            val prev = text[start - 1]
            if (prev == '\n') break
            if (prev in TERMINAL || prev in CLOSERS && start >= 2 && endsSentenceAt(text, start - 1)) break
            start--
        }
        var end = i
        while (end < text.length && text[end] != '\n' && text[end] !in TERMINAL) end++
        // Take the whole terminal run (！？, ……) and any closers after it.
        while (end < text.length && text[end] in TERMINAL) end++
        while (end < text.length && text[end] in CLOSERS) end++
        while (start < end && text[start].isWhitespace()) start++
        return start until end
    }

    fun around(text: String, index: Int): String = rangeAround(text, index).let { if (it.isEmpty()) "" else text.substring(it.first, it.last + 1).trim() }

    /** A closer at [i] ends a sentence when the run of closers before it starts right after a terminal mark. */
    private fun endsSentenceAt(text: String, i: Int): Boolean {
        var k = i
        while (k >= 0 && text[k] in CLOSERS) k--
        return k >= 0 && text[k] in TERMINAL
    }
}

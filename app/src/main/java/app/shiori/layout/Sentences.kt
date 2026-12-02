package app.shiori.layout

/**
 * The sentence around a character, for running text (the EPUB reader): there the unit of translation is the
 * sentence you tapped in, not the paragraph. Sentences end at 。！？!?, plus any closing quotes or brackets right
 * after; a line break ends one too. A run of …/‥ is usually a pause inside a sentence (それは……たしかに), so it ends one
 * only when what follows it (after closing quotes) is the end of the text, a line break or whitespace; a run attached
 * to a 。！？ mark is taken along with it. Leading quotes/brackets stay with the sentence they open.
 */
object Sentences {
    private val TERMINAL = "。．！？!?…‥".toSet()
    private val ELLIPSIS = "…‥".toSet()
    private val CLOSERS = "」』）】〕》〉)]}”’\"'".toSet()

    /** [start, end) of the sentence containing [index] in [text]. */
    fun rangeAround(text: String, index: Int): IntRange {
        if (text.isEmpty()) return IntRange.EMPTY
        val i = index.coerceIn(0, text.length - 1)
        var start = i
        while (start > 0) {
            val prev = text[start - 1]
            if (prev == '\n') break
            if (endsSentenceAt(text, start - 1)) break
            start--
        }
        var end = i
        while (end < text.length && text[end] != '\n' && !(text[end] in TERMINAL && terminalEnds(text, end))) end++
        // Take the whole terminal run (！？, ……) and any closers after it.
        while (end < text.length && text[end] in TERMINAL) end++
        while (end < text.length && text[end] in CLOSERS) end++
        while (start < end && text[start].isWhitespace()) start++
        return start until end
    }

    fun around(text: String, index: Int): String = rangeAround(text, index).let { if (it.isEmpty()) "" else text.substring(it.first, it.last + 1).trim() }

    /**
     * True if a sentence ends right after the mark or closers at [i]: the closers' run starts right after a mark that
     * [terminalEnds].
     */
    fun endsSentenceAt(text: String, i: Int): Boolean {
        var k = i
        while (k >= 0 && text[k] in CLOSERS) k--
        return k >= 0 && text[k] in TERMINAL && terminalEnds(text, k)
    }

    /**
     * True if the terminal mark at [p] ends a sentence. 。！？!? always do. A …/‥ does only as the last of its run, and
     * then when the run follows such a mark, or what follows it (after closers) is the end of the text or whitespace
     * (a line break included); a run followed directly by 。！？!? leaves the ending to that mark.
     */
    fun terminalEnds(text: String, p: Int): Boolean {
        if (text[p] !in ELLIPSIS) return true
        if (p + 1 < text.length && text[p + 1] in ELLIPSIS) return false
        var s = p
        while (s > 0 && text[s - 1] in ELLIPSIS) s--
        if (s > 0 && text[s - 1] in TERMINAL) return true
        var q = p + 1
        if (q < text.length && text[q] in TERMINAL) return false
        while (q < text.length && text[q] in CLOSERS) q++
        return q >= text.length || text[q].isWhitespace()
    }
}

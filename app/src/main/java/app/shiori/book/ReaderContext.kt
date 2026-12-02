package app.shiori.book

import app.shiori.layout.Sentences

/**
 * The book text sent along as context when the reader translates a sentence or a selection: what comes before it,
 * so a line like 「いつもどおりと思っちゃってる」 can be read with the lines it refers to.
 *
 * The page sends up to 400 characters before the tapped block ("\n" between blocks); this keeps the last
 * [MAX_CONTEXT] of the text before the sentence and starts it at a sentence boundary, so it never opens mid-sentence.
 */
object ReaderContext {
    const val MAX_CONTEXT = 200

    private val TERMINAL = "。．！？!?…‥".toSet()
    private val CLOSERS = "」』）】〕》〉)]}”’\"'".toSet()

    /**
     * Context for the sentence that starts at [sentenceStart] in [paragraph]: [before] (the blocks before the
     * paragraph) + the paragraph's text before the sentence. Empty when there is none.
     */
    fun forSentence(before: String, paragraph: String, sentenceStart: Int): String {
        val inBlock = paragraph.substring(0, sentenceStart.coerceIn(0, paragraph.length))
        return tidy(if (inBlock.isBlank()) before else before + "\n" + inBlock)
    }

    /** Context for a selection: the text before it. */
    fun forSelection(before: String): String = tidy(before)

    private fun tidy(text: String): String {
        if (text.length <= MAX_CONTEXT) return text.trim()
        val window = text.takeLast(MAX_CONTEXT)
        for (i in 1 until window.length) if (boundaryAt(window, i)) return window.substring(i).trim()
        return window.trim()
    }

    /** True if a sentence may start at [i]: after a line break, or after 。！？ or a …… that ends a sentence (and closing quotes that follow them). */
    private fun boundaryAt(s: String, i: Int): Boolean {
        val next = s[i]
        if (next in CLOSERS || next in TERMINAL) return false // still part of the sentence that just ended
        var j = i - 1
        if (s[j] == '\n') return true
        while (j > 0 && s[j] in CLOSERS) j--
        return s[j] in TERMINAL && Sentences.terminalEnds(s, j)
    }
}

package app.shiori.dict

const val MAX_SELECTION = 500

private val WHITESPACE = Regex("\\s+")

/** The text of a selection made in another app: trimmed, line breaks folded to spaces, at most [MAX_SELECTION] chars. */
fun selectionText(raw: CharSequence?): String {
    val folded = raw?.toString().orEmpty().replace(WHITESPACE, " ").trim()
    if (folded.length <= MAX_SELECTION) return folded
    val end = if (Character.isHighSurrogate(folded[MAX_SELECTION - 1])) MAX_SELECTION - 1 else MAX_SELECTION
    return folded.substring(0, end).trim()
}

/**
 * The Dictionary tab's search for text selected elsewhere. A word, conjugated form or phrase is searched as it is; a
 * sentence (nothing found for the whole text) is searched by the longest dictionary word at its start.
 */
class SelectionSearch(
    private val wordSearch: (query: String, englishReady: Boolean, cancelled: () -> Boolean) -> List<SearchHit>,
    /** Length of the longest dictionary word at the start of the text, 0 when there is none. */
    private val leadingWordLength: (String) -> Int,
) {
    fun search(text: String, englishReady: Boolean, cancelled: () -> Boolean): List<SearchHit> {
        val whole = wordSearch(text, englishReady, cancelled)
        if (whole.isNotEmpty()) return whole
        val length = leadingWordLength(text)
        if (length <= 0 || length >= text.length) return whole
        return wordSearch(text.substring(0, length), englishReady, cancelled)
    }
}

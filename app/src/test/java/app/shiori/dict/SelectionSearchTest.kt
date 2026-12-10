package app.shiori.dict

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SelectionSearchTest {
    private fun hit(word: String) = SearchHit(word, word, "D", 0, MatchKind.EXACT)

    private class Fake(val known: Map<String, List<SearchHit>>, val leading: Int) {
        val queries = mutableListOf<String>()
        val search = SelectionSearch(
            wordSearch = { q, _, _ -> queries += q; known[q].orEmpty() },
            leadingWordLength = { leading },
        )
    }

    @Test fun aWordIsSearchedAsItIs() {
        val f = Fake(mapOf("食べました" to listOf(hit("食べる"))), leading = 5)
        assertEquals(listOf("食べる"), f.search.search("食べました", true) { false }.map { it.expression })
        assertEquals(listOf("食べました"), f.queries)
    }

    @Test fun aSentenceIsSearchedByItsLeadingWord() {
        val f = Fake(mapOf("今日" to listOf(hit("今日"))), leading = 2)
        assertEquals(listOf("今日"), f.search.search("今日は天気がいい", true) { false }.map { it.expression })
        assertEquals(listOf("今日は天気がいい", "今日"), f.queries)
    }

    @Test fun nothingIsFoundWhenNoWordStartsTheText() {
        val f = Fake(emptyMap(), leading = 0)
        assertTrue(f.search.search("xyz", true) { false }.isEmpty())
        assertEquals(listOf("xyz"), f.queries)
    }

    @Test fun theSelectionIsTrimmedAndFolded() {
        assertEquals("今日は 天気", selectionText("  今日は\n 天気 \n"))
        assertEquals("", selectionText(null))
        assertEquals("", selectionText("  \n"))
    }

    @Test fun aLongSelectionIsCutWithoutSplittingAPair() {
        val long = "あ".repeat(MAX_SELECTION - 1) + "𠮷"
        assertEquals(MAX_SELECTION - 1, selectionText(long).length)
        assertEquals(MAX_SELECTION, selectionText("あ".repeat(MAX_SELECTION + 10)).length)
    }
}

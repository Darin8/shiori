package app.shiori.grammar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GrammarBreakdownTest {
    private val reply = """
        {"translation": "Sorry to wake you, but it's another start-up test.",
         "points": [
           {"text": "起きてもらった", "pattern": "〜てもらう", "meaning": "have someone do something", "explanation": "You woke up for her.", "level": "N4"},
           {"text": "けど", "pattern": "けど", "meaning": "but", "explanation": "Softens what follows.", "level": "jlpt n5"},
           {"text": "なの", "pattern": "", "explanation": "dropped: no pattern"}
         ]}
    """.trimIndent()

    @Test fun `reads the translation and points, dropping a point without a pattern`() {
        val b = parseBreakdown(reply)
        assertEquals("Sorry to wake you, but it's another start-up test.", b.translation)
        assertEquals(listOf("〜てもらう", "けど"), b.points.map { it.pattern })
        assertEquals(listOf("N4", "N5"), b.points.map { it.level })
    }

    @Test fun `ignores Markdown fences and reasoning around the JSON`() {
        val b = parseBreakdown("<think>let me see {draft}</think>\n```json\n$reply\n```")
        assertEquals(2, b.points.size)
    }

    @Test(expected = GrammarFormatException::class)
    fun `a reply without JSON is an error`() {
        parseBreakdown("Sorry, I can't help with that.")
    }

    @Test(expected = GrammarFormatException::class)
    fun `malformed JSON is an error`() {
        parseBreakdown("""{"translation": "x", "points": [ {"pattern": }""")
    }

    @Test fun `the cached form reads back the same`() {
        val b = parseBreakdown(reply)
        assertEquals(b, parseBreakdown(b.toJson()))
    }

    @Test fun `points are found in order, a repeated text after the previous one`() {
        val sentence = "見て、見てよ"
        val points = listOf(point("見て"), point("見て"), point("よ"), point("ない"))
        assertEquals(listOf(0..1, 3..4, 5..5, null), locatePoints(sentence, points))
    }

    @Test fun `spaces the model added are ignored when locating`() {
        assertEquals(listOf(2..5), locatePoints("今回も起動実験", listOf(point("も 起動 実"))))
    }

    @Test fun `a point without text has no place`() {
        assertNull(locatePoints("これ", listOf(point(""))).single())
    }

    private fun point(text: String) = GrammarPoint(text, "p", "", "e", null)
}

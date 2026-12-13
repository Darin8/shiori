package app.shiori.backlog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BacklogPicksTest {
    private fun entry(id: Long, text: String) = BacklogEntry(id = id, text = text, createdAt = id, updatedAt = id, hasAudio = false)

    private val older = entry(1, "おはよう。調子はどう？")
    private val newer = entry(2, "すべて順調です")

    @Test fun `a hold picks the sentence under the finger and a second toggle removes it`() {
        val picked = togglePick(emptyList(), older, 7)
        assertEquals(listOf(Pick(1, 5, 11)), picked)
        assertTrue(togglePick(picked, older, 6).isEmpty())
    }

    @Test fun `picked text follows the order the game showed the lines`() {
        var picks = togglePick(emptyList(), newer, 0)
        picks = togglePick(picks, older, 7)
        picks = togglePick(picks, older, 0)
        assertEquals("おはよう。調子はどう？\nすべて順調です", pickedText(picks, listOf(newer, older)))
    }

    @Test fun `a pick of a line that is gone is left out`() {
        assertEquals("すべて順調です", pickedText(listOf(Pick(9, 0, 3), Pick(2, 0, 7)), listOf(newer)))
        // The entry's text was replaced by a shorter read since it was picked.
        assertEquals("", pickedText(listOf(Pick(2, 0, 20)), listOf(newer)))
    }

    @Test fun `words are found left to right, unknown characters skipped`() {
        val lengths = mapOf(0 to 2, 2 to 1, 5 to 2)
        assertEquals(listOf(0..1, 2..2, 5..6), wordRanges("今日は？？天気") { lengths[it] ?: 0 })
    }
}

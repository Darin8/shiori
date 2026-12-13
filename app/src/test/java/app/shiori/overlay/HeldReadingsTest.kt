package app.shiori.overlay

import app.shiori.ocr.Box
import app.shiori.ocr.OcrLine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class HeldReadingsTest {
    private fun line(text: String, box: Box) = OcrLine(text, box, emptyList(), false)
    private val place = Box(100f, 500f, 700f, 540f)
    private val shown = line("では主客分離作業に入ります", place)
    private val held = HeldReadings(shown, listOf(RubyMark("しゅかく", Box(140f, 500f, 220f, 540f), false, 40f)))

    @Test fun `the same line read again a little shifted and misread keeps its readings`() {
        val again = line("では主容分離作業に入ります", Box(103f, 502f, 698f, 541f))
        val (kept, fresh) = carryReadings(listOf(held), listOf(again))
        assertSame(held.marks, kept.single().marks)
        assertTrue(fresh.isEmpty())
    }

    @Test fun `readings of a line that is gone are dropped`() {
        val (kept, fresh) = carryReadings(listOf(held), emptyList())
        assertTrue(kept.isEmpty())
        assertTrue(fresh.isEmpty())
    }

    @Test fun `a different line in the same place gets new readings`() {
        val next = line("了解しました、始めます", place)
        val (kept, fresh) = carryReadings(listOf(held), listOf(next))
        assertTrue(kept.isEmpty())
        assertEquals(listOf(next), fresh.map { it.line })
    }

    @Test fun `the same text elsewhere on screen gets new readings`() {
        val moved = line(shown.text, Box(100f, 100f, 700f, 140f))
        assertEquals(listOf(moved), carryReadings(listOf(held), listOf(moved)).second.map { it.line })
    }

    @Test fun `a fuller read of the line gets new readings`() {
        val partial = HeldReadings(line("出力は定常出力の22%が", place), emptyList())
        val full = line("出力は定常出力の22%が限界値となっています", place)
        assertEquals(listOf(full), carryReadings(listOf(partial), listOf(full)).second.map { it.line })
    }

    @Test fun `readings follow the text read most often`() {
        val misread = line("では主容分難作業に入ります", place)
        val right = line("では主客分離作業に入ります", place)
        var state = listOf(HeldReadings(misread, emptyList()))
        // One more read each: the right text ties first, which keeps what is drawn, then wins.
        val (tie, tieFresh) = carryReadings(state, listOf(right))
        assertTrue(tieFresh.isEmpty())
        state = tie
        val (_, fresh) = carryReadings(state, listOf(right))
        assertEquals(listOf(right), fresh.map { it.line })
        assertEquals(mapOf("では主容分難作業に入ります" to 1, "では主客分離作業に入ります" to 2), fresh.single().votes)
    }
}

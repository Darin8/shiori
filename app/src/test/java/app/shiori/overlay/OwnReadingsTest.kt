package app.shiori.overlay

import app.shiori.hotkey.keepsBacklog
import app.shiori.ocr.Box
import app.shiori.ocr.OcrLine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OwnReadingsTest {
    private fun line(text: String, box: Box, vertical: Boolean = false) = OcrLine(text, box, emptyList(), vertical)

    // 実験 drawn at y 500..540 (thickness 40): its reading じっけん sits just above, around y 470..495.
    private val mark = RubyMark("じっけん", Box(300f, 500f, 380f, 540f), vertical = false, thickness = 40f)

    @Test fun `kana read where a reading was drawn is dropped`() {
        val own = line("じっけん", Box(305f, 472f, 375f, 494f))
        val game = line("インターコネクション", Box(200f, 500f, 700f, 540f))
        assertEquals(listOf(game), dropOwnReadings(listOf(own, game), listOf(mark)))
    }

    @Test fun `a reading read with stray punctuation is dropped`() {
        val own = line("じっけん、", Box(305f, 472f, 375f, 494f))
        assertEquals(emptyList<Any>(), dropOwnReadings(listOf(own), listOf(mark)))
    }

    @Test fun `a line of the game's own kana in the band is kept`() {
        // The first line of a two-line subtitle sits where the readings of the second line's kanji are drawn.
        val game = line("そう――いつかあなたにも", Box(200f, 472f, 700f, 494f))
        assertEquals(listOf(game), dropOwnReadings(listOf(game), listOf(mark)))
    }

    @Test fun `a misread reading is still dropped`() {
        val own = line("じつけん", Box(305f, 472f, 375f, 494f))
        assertEquals(emptyList<OcrLine>(), dropOwnReadings(listOf(own), listOf(mark)))
    }

    @Test fun `kanji text in the band is kept`() {
        val l = line("実験", Box(305f, 472f, 375f, 494f))
        assertEquals(listOf(l), dropOwnReadings(listOf(l), listOf(mark)))
    }

    @Test fun `kana elsewhere on screen is kept`() {
        val l = line("ひかり", Box(305f, 100f, 375f, 122f))
        assertEquals(listOf(l), dropOwnReadings(listOf(l), listOf(mark)))
    }

    @Test fun `a reading beside a vertical word is dropped`() {
        val v = RubyMark("かいし", Box(500f, 100f, 540f, 180f), vertical = true, thickness = 40f)
        val own = line("かいし", Box(545f, 110f, 565f, 170f), vertical = true)
        assertEquals(emptyList<OcrLine>(), dropOwnReadings(listOf(own), listOf(v)))
    }

    @Test fun `nothing drawn keeps everything`() {
        val l = line("ひかり", Box(305f, 472f, 375f, 494f))
        assertEquals(listOf(l), dropOwnReadings(listOf(l), emptyList()))
    }

    @Test fun `AnkiDroid and Settings stay out of the Backlog`() {
        assertFalse(keepsBacklog("com.ichi2.anki"))
        assertFalse(keepsBacklog("com.ichi2.anki.debug"))
        assertFalse(keepsBacklog("com.android.settings"))
        assertFalse(keepsBacklog(null))
        assertTrue(keepsBacklog("xyz.aethersx2.android"))
        assertTrue(keepsBacklog("com.ichi2.ankiish"))
    }
}

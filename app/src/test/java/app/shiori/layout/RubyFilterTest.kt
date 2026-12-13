package app.shiori.layout

import app.shiori.ocr.Box
import app.shiori.ocr.OcrLine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RubyFilterTest {
    private fun line(text: String, l: Float, t: Float, r: Float, b: Float, vertical: Boolean = false) =
        OcrLine(text, Box(l, t, r, b), emptyList(), vertical)

    private val body = line("今日は天気", 100f, 100f, 350f, 150f)

    @Test fun kanaLineAboveALargerKanjiLineIsDropped() {
        val ruby = line("きょう", 100f, 84f, 160f, 100f)
        assertEquals(listOf(body), dropRuby(listOf(ruby, body)))
    }

    @Test fun rubyTouchingOrSlightlyIntrudingIntoTheBaseBoxIsDropped() {
        val ruby = line("てんき", 250f, 94f, 310f, 106f)
        assertEquals(listOf(body), dropRuby(listOf(body, ruby)))
    }

    @Test fun verticalRubyRightOfAVerticalColumnIsDropped() {
        val col = line("今日は天気", 100f, 100f, 150f, 350f, vertical = true)
        val ruby = line("きょう", 150f, 100f, 166f, 160f, vertical = true)
        assertEquals(listOf(col), dropRuby(listOf(col, ruby)))
    }

    @Test fun verticalRubyOnTheLeftIsKept() {
        val col = line("今日は天気", 100f, 100f, 150f, 350f, vertical = true)
        val left = line("きょう", 84f, 100f, 100f, 160f, vertical = true)
        assertEquals(2, dropRuby(listOf(col, left)).size)
    }

    @Test fun kanaLineOfSimilarSizeIsKept() {
        val kana = line("きょうは", 100f, 58f, 220f, 98f)
        assertEquals(2, dropRuby(listOf(kana, body)).size)
    }

    @Test fun smallKanaLineBelowTheBodyIsKept() {
        val below = line("きょう", 100f, 152f, 160f, 168f)
        assertEquals(2, dropRuby(listOf(body, below)).size)
    }

    @Test fun smallKanaLineFarAboveIsKept() {
        val far = line("きょう", 100f, 0f, 160f, 16f)
        assertEquals(2, dropRuby(listOf(far, body)).size)
    }

    @Test fun smallKanaLineWithoutHorizontalOverlapIsKept() {
        val aside = line("きょう", 400f, 84f, 460f, 100f)
        assertEquals(2, dropRuby(listOf(aside, body)).size)
    }

    @Test fun smallLineWithKanjiIsKept() {
        val note = line("注意", 100f, 84f, 140f, 100f)
        assertEquals(2, dropRuby(listOf(note, body)).size)
    }

    @Test fun baseWithoutKanjiKeepsItsSmallKanaLine() {
        val kanaBody = line("きょうはいいてんき", 100f, 100f, 350f, 150f)
        val small = line("ふりがな", 100f, 84f, 160f, 100f)
        assertEquals(2, dropRuby(listOf(small, kanaBody)).size)
    }

    @Test fun orientationMustMatch() {
        val ruby = line("きょう", 100f, 84f, 160f, 100f)
        val col = line("今日は天気", 100f, 100f, 150f, 350f, vertical = true)
        assertEquals(2, dropRuby(listOf(ruby, col)).size)
    }

    @Test fun rubyOverAShortBaseIsDroppedEvenWhenLonger() {
        val base = line("命", 100f, 100f, 150f, 150f)
        val ruby = line("いのち", 90f, 84f, 160f, 100f)
        assertEquals(listOf(base), dropRuby(listOf(ruby, base)))
    }

    @Test fun orderAndUnrelatedLinesAreKept() {
        val a = line("メニュー", 0f, 0f, 100f, 30f)
        val b = line("設定", 0f, 40f, 60f, 70f)
        assertEquals(listOf(a, b), dropRuby(listOf(a, b)))
        assertEquals(emptyList<OcrLine>(), dropRuby(emptyList()))
    }

    @Test fun rubyMisreadWithPunctuationIsStillDropped() {
        for (t in listOf("よてい」へいそう", "いく:よう", "ぬしかたちぶんなん、さぎょう", "「ゅつりょく「ていじょう")) {
            val ruby = line(t, 100f, 84f, 160f, 100f)
            assertEquals(t, listOf(body), dropRuby(listOf(ruby, body)))
        }
    }

    @Test fun aSmallLineWithKanjiOrLatinIsKept() {
        assertEquals(2, dropRuby(listOf(line("きょう日", 100f, 84f, 160f, 100f), body)).size)
        assertEquals(2, dropRuby(listOf(line("OKよ", 100f, 84f, 160f, 100f), body)).size)
        assertEquals(2, dropRuby(listOf(line("「」", 100f, 84f, 160f, 100f), body)).size)
    }

    @Test fun aReadingWithALongVowelReadAsIchiIsStillDropped() {
        val ruby = line("りかい一でき", 100f, 84f, 160f, 100f)
        assertEquals(listOf(body), dropRuby(listOf(ruby, body)))
    }

    @Test fun `一 counts as a misread bar only after kana`() {
        assertTrue(isKanaOnly("りかい一でき"))
        assertFalse(isKanaOnly("一つ"))
    }
}

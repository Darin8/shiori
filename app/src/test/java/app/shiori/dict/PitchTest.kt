package app.shiori.dict

import org.junit.Assert.assertEquals
import org.junit.Test

class PitchTest {
    private fun shape(reading: String, position: Int) = pitchPattern(reading, position).joinToString("") { if (it.high) "H" else "L" }

    @Test fun `small kana join the mora before them`() {
        assertEquals(listOf("きょ", "う"), splitMorae("きょう"))
        assertEquals(listOf("シュ", "ッ", "ト"), splitMorae("シュット"))
        assertEquals(listOf("ふぁ", "ん"), splitMorae("ふぁん"))
    }

    @Test fun `a leading small kana stands alone and ッ ー ン are morae`() {
        assertEquals(listOf("ゃ", "あ"), splitMorae("ゃあ"))
        assertEquals(listOf("こ", "ー", "ひ", "ー"), splitMorae("こーひー"))
        assertEquals(listOf("に", "ほ", "ん"), splitMorae("にほん"))
    }

    @Test fun `flat word is low then high`() = assertEquals("LHH", shape("さくら", 0))

    @Test fun `head-high word falls after the first mora`() = assertEquals("HLL", shape("いのち", 1))

    @Test fun `middle-high word rises after the first mora and falls after the accent mora`() {
        assertEquals("LHL", shape("たまご", 2))
        assertEquals("LHHL", shape("ひこうき", 3))
    }

    @Test fun `tail-high word stays high to the last mora`() = assertEquals("LHH", shape("おとこ", 3))

    @Test fun `a compound mora counts once when placing the fall`() {
        assertEquals("LHL", shape("きょうと", 2))
        assertEquals("LHH", shape("きょうと", 3))
    }

    @Test fun `distinct positions keep dictionary order`() {
        val p = listOf(PitchAccent("A", 2), PitchAccent("A", 0), PitchAccent("B", 2))
        assertEquals(listOf(2, 0), distinctPositions(p))
    }
}

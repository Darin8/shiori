package app.shiori.book

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderCardsTest {
    @Test fun noMatchTakesTheTappedCharacterAndFiveMore() {
        assertEquals("No match for 「吾輩は猫であ」", noMatchMessage("吾輩は猫である。名前はまだ無い。", 0))
        assertEquals("No match for 「猫である。名」", noMatchMessage("吾輩は猫である。名前はまだ無い。", 3))
    }

    @Test fun noMatchNearTheEndAndWithBreaks() {
        assertEquals("No match for 「い。」", noMatchMessage("まだ無い。", 3))
        assertEquals("No match for 「あ い」", noMatchMessage("あ\n い", 0))
        assertEquals("No match for 「」", noMatchMessage("", 0))
    }

    @Test fun closingTouchIsSwallowedUntilItEnds() {
        val s = TouchSwallow()
        assertFalse(s.consumes(false))
        s.begin()
        assertTrue(s.consumes(false))
        assertTrue(s.end())
        assertFalse(s.consumes(false))
        assertFalse(s.end())
        assertTrue(s.consumes(true))
    }

    @Test fun translateGoesFirstAndNeverNegative() {
        assertEquals(0, translateOrder(emptyList()))
        assertEquals(0, translateOrder(listOf(0, 0, 5)))
        assertEquals(4, translateOrder(listOf(5, 9)))
        assertEquals(0, translateOrder(listOf(-3, 1)))
    }
}

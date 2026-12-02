package app.shiori.book

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PendingPlaceTest {
    @Test
    fun takeReturnsTheLastSetPlaceOnce() {
        val p = PendingPlace()
        p.set(3, 10, 0.1)
        p.set(4, 20, 1.5)
        assertEquals(ReadingPosition(4, 20, 1.0), p.take())
        assertNull(p.take())
    }

    @Test
    fun nothingPendingInitiallyOrAfterClearOrNegativeChapter() {
        val p = PendingPlace()
        assertNull(p.take())
        p.set(1, 2, 0.5)
        p.clear()
        assertNull(p.take())
        p.set(1, 2, 0.5)
        p.set(-1, 0, 0.0)
        assertNull(p.take())
    }
}

package app.shiori.backlog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AudioWindowsTest {
    private val max = 1000L

    @Test fun `closing with nothing open gives nothing`() {
        assertNull(AudioWindows().close(500, max))
    }

    @Test fun `a window closes at the given position`() {
        val w = AudioWindows()
        w.open(1, 100)
        assertEquals(AudioWindows.Closed(1, 100, 600), w.close(600, max))
        assertNull(w.close(700, max))
    }

    @Test fun `a window never runs past the maximum length`() {
        val w = AudioWindows()
        w.open(1, 100)
        assertEquals(AudioWindows.Closed(1, 100, 1100), w.close(50_000, max))
    }

    @Test fun `closing for another entry leaves the window open`() {
        val w = AudioWindows()
        w.open(2, 100)
        assertNull(w.close(500, max, entryId = 1))
        assertEquals(AudioWindows.Closed(2, 100, 500), w.close(500, max, entryId = 2))
    }

    @Test fun `a position before the start gives an empty window`() {
        val w = AudioWindows()
        w.open(1, 100)
        assertEquals(AudioWindows.Closed(1, 100, 100), w.close(40, max))
    }

    @Test fun `dropping forgets the window`() {
        val w = AudioWindows()
        w.open(1, 100)
        w.drop()
        assertNull(w.close(500, max))
    }
}

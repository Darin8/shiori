package app.shiori.backlog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AudioWindowsTest {
    @Test fun `the first line has no pass before it`() {
        val w = AudioWindows()
        assertNull(w.appear(1, 500))
        assertEquals(AudioWindows.Closed(1, 500, 500, null), w.closeOpen(1))
    }

    @Test fun `the pass before a line is the last one, whatever it read`() {
        val w = AudioWindows()
        w.appear(1, 100)
        w.pass(300); w.pass(600)
        assertNull(w.take(1))
        val closed = w.appear(2, 900)
        assertEquals(AudioWindows.Closed(1, 100, 100, 600), closed)
        assertEquals(closed, w.take(1))
        assertNull(w.take(1))
        assertEquals(AudioWindows.Closed(2, 600, 900, null), w.closeOpen(2))
    }

    @Test fun `closing for another entry leaves the window open`() {
        val w = AudioWindows()
        w.appear(2, 100)
        assertNull(w.closeOpen(1))
        assertEquals(AudioWindows.Closed(2, 100, 100, null), w.closeOpen(2))
        assertNull(w.closeOpen(2))
    }

    @Test fun `taking all gives the pending windows then the newest, once`() {
        val w = AudioWindows()
        w.appear(1, 100); w.pass(200); w.appear(2, 300); w.pass(350); w.appear(3, 400)
        assertEquals(
            listOf(
                AudioWindows.Closed(1, 100, 100, 200),
                AudioWindows.Closed(2, 200, 300, 350),
                AudioWindows.Closed(3, 350, 400, null),
            ),
            w.takeAll(),
        )
        assertEquals(emptyList<AudioWindows.Closed>(), w.takeAll())
    }

    @Test fun `dropping forgets windows and the last pass`() {
        val w = AudioWindows()
        w.appear(1, 100); w.appear(2, 300)
        w.drop()
        assertEquals(emptyList<AudioWindows.Closed>(), w.takeAll())
        assertNull(w.appear(3, 900))
        assertEquals(AudioWindows.Closed(3, 900, 900, null), w.closeOpen(3))
    }
}

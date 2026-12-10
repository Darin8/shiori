package app.shiori.capture

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class PcmRingTest {
    private fun shorts(vararg v: Int) = ShortArray(v.size) { v[it].toShort() }

    @Test fun `snapshot is oldest first before it wraps`() {
        val ring = PcmRing(5)
        ring.write(shorts(1, 2, 3))
        assertArrayEquals(shorts(1, 2, 3), ring.snapshot())
    }

    @Test fun `keeps the newest samples once full`() {
        val ring = PcmRing(4)
        ring.write(shorts(1, 2, 3))
        ring.write(shorts(4, 5, 6))
        assertArrayEquals(shorts(3, 4, 5, 6), ring.snapshot())
    }

    @Test fun `a write larger than the capacity keeps its tail`() {
        val ring = PcmRing(3)
        ring.write(shorts(1, 2, 3, 4, 5, 6, 7))
        assertArrayEquals(shorts(5, 6, 7), ring.snapshot())
    }

    @Test fun `count limits how much of the array is written`() {
        val ring = PcmRing(4)
        ring.write(shorts(1, 2, 3, 9, 9), 3)
        assertArrayEquals(shorts(1, 2, 3), ring.snapshot())
    }

    @Test fun `clear empties it`() {
        val ring = PcmRing(4)
        ring.write(shorts(1, 2))
        ring.clear()
        assertEquals(0, ring.snapshot().size)
        ring.write(shorts(7))
        assertArrayEquals(shorts(7), ring.snapshot())
    }
}

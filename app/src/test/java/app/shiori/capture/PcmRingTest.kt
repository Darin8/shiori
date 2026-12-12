package app.shiori.capture

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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

    @Test fun `position counts every sample written and survives clear`() {
        val ring = PcmRing(4)
        assertEquals(0L, ring.position)
        ring.write(shorts(1, 2, 3))
        ring.write(shorts(4, 5, 6))
        assertEquals(6L, ring.position)
        ring.clear()
        assertEquals(6L, ring.position)
    }

    @Test fun `extract returns the samples between two absolute positions`() {
        val ring = PcmRing(10)
        ring.write(shorts(1, 2, 3, 4, 5, 6))
        assertArrayEquals(shorts(2, 3, 4), ring.extract(1, 4))
    }

    @Test fun `extract works across the wrap`() {
        val ring = PcmRing(4)
        ring.write(shorts(1, 2, 3))
        ring.write(shorts(4, 5, 6))
        assertArrayEquals(shorts(4, 5), ring.extract(3, 5))
    }

    @Test fun `extract clips a range that is partly overwritten`() {
        val ring = PcmRing(4)
        ring.write(shorts(1, 2, 3, 4, 5, 6))
        assertArrayEquals(shorts(3, 4, 5), ring.extract(0, 5))
    }

    @Test fun `extract clips a range that runs past the newest sample`() {
        val ring = PcmRing(4)
        ring.write(shorts(1, 2, 3))
        assertArrayEquals(shorts(2, 3), ring.extract(1, 99))
    }

    @Test fun `extract is null when the range is overwritten, empty or not written yet`() {
        val ring = PcmRing(4)
        ring.write(shorts(1, 2, 3, 4, 5, 6, 7, 8))
        assertNull(ring.extract(0, 3))
        assertNull(ring.extract(5, 5))
        assertNull(ring.extract(8, 12))
    }

    @Test fun `extract after clear reports earlier positions as overwritten`() {
        val ring = PcmRing(4)
        ring.write(shorts(1, 2, 3))
        ring.clear()
        assertNull(ring.extract(0, 3))
        ring.write(shorts(9))
        assertArrayEquals(shorts(9), ring.extract(0, 99))
    }
}

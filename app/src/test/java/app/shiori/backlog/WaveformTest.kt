package app.shiori.backlog

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class WaveformTest {
    @Test fun `each bucket gets the loudest sample of its part`() {
        val pcm = shortArrayOf(100, -200, 0, 50, Short.MAX_VALUE, 0, 10, -10)
        val peaks = waveformPeaks(pcm, 4)
        assertEquals(4, peaks.size)
        assertEquals(200f / Short.MAX_VALUE, peaks[0], 1e-6f)
        assertEquals(50f / Short.MAX_VALUE, peaks[1], 1e-6f)
        assertEquals(1f, peaks[2], 1e-6f)
        assertEquals(10f / Short.MAX_VALUE, peaks[3], 1e-6f)
    }

    @Test fun `the most negative sample stays within one`() {
        assertEquals(1f, waveformPeaks(shortArrayOf(Short.MIN_VALUE), 1)[0], 0f)
    }

    @Test fun `silence and no sound give zeros`() {
        assertArrayEquals(floatArrayOf(0f, 0f, 0f), waveformPeaks(ShortArray(10), 3), 0f)
        assertArrayEquals(floatArrayOf(0f, 0f), waveformPeaks(ShortArray(0), 2), 0f)
    }

    @Test fun `more buckets than samples leaves the extra ones empty`() {
        val peaks = waveformPeaks(shortArrayOf(Short.MAX_VALUE, Short.MAX_VALUE), 4)
        assertEquals(4, peaks.size)
        assertEquals(2, peaks.count { it == 1f })
    }

    @Test fun `a wav has a header and the samples`() {
        val wav = pcmToWav(shortArrayOf(1, -2, 3), 16000)
        assertEquals(44 + 6, wav.size)
        val b = ByteBuffer.wrap(wav).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals("RIFF", String(wav, 0, 4))
        assertEquals(36 + 6, b.getInt(4))
        assertEquals(16000, b.getInt(24))
        assertEquals(6, b.getInt(40))
        assertEquals(-2, b.getShort(46).toInt())
    }
}

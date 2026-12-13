package app.shiori.capture

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SpeechSegmentsTest {
    private val rate = 16_000
    private val w = SPEECH_WINDOW

    /** Probabilities from a spec such as "0.1*4, 0.9*10": a value and how many windows it lasts. */
    private fun probs(vararg parts: Pair<Float, Int>): FloatArray =
        parts.flatMap { (p, n) -> List(n) { p } }.toFloatArray()

    private fun segments(p: FloatArray, samples: Int = p.size * w) = speechSegments(p, samples)

    @Test fun `no speech gives no segments`() {
        assertEquals(emptyList<IntRange>(), segments(probs(0.1f to 40)))
    }

    @Test fun `a run of speech is padded by 30 ms each side`() {
        // 4 quiet, 20 speech, 20 quiet windows.
        val s = segments(probs(0.1f to 4, 0.9f to 20, 0.1f to 20))
        val pad = rate * 30 / 1000
        assertEquals(listOf((4 * w - pad) until (24 * w + pad)), s)
    }

    @Test fun `speech shorter than 250 ms is dropped`() {
        // 7 windows = 224 ms
        assertEquals(emptyList<IntRange>(), segments(probs(0.1f to 4, 0.9f to 7, 0.1f to 20)))
        // 9 windows = 288 ms
        assertEquals(1, segments(probs(0.1f to 4, 0.9f to 9, 0.1f to 20)).size)
    }

    @Test fun `a dip above the negative threshold does not end speech`() {
        // 0.4 is under the threshold of 0.5 but not under 0.35.
        val s = segments(probs(0.9f to 10, 0.4f to 10, 0.9f to 10, 0.1f to 20))
        assertEquals(1, s.size)
    }

    @Test fun `silence shorter than 100 ms joins two runs and a longer one splits them`() {
        // Silence counts from its first quiet window to the last: 100 ms is reached by the 5th quiet window.
        assertEquals(1, segments(probs(0.9f to 10, 0.1f to 4, 0.9f to 10, 0.1f to 10)).size)
        assertEquals(2, segments(probs(0.9f to 10, 0.1f to 5, 0.9f to 10, 0.1f to 10)).size)
    }

    @Test fun `close segments split the gap between them instead of overlapping`() {
        val p = probs(0.9f to 10, 0.1f to 5, 0.9f to 10, 0.1f to 10)
        val s = segments(p)
        // The gap is 5 windows (2560 samples), above two pads (960): both sides get a full pad.
        assertEquals(10 * w + 480, s[0].last + 1)
        assertEquals(15 * w - 480, s[1].first)
        // With 100 ms pads (3200 samples) the gap is under two pads: the neighbours meet in its middle.
        val tight = speechSegments(p, p.size * w, SpeechParams(padMs = 100))
        assertEquals(tight[0].last + 1, tight[1].first)
    }

    @Test fun `speech running to the end of the buffer ends there`() {
        val s = segments(probs(0.1f to 4, 0.9f to 20), samples = 24 * w)
        assertEquals(24 * w, s.single().last + 1)
    }

    @Test fun `padding stays inside the buffer`() {
        val s = segments(probs(0.9f to 20, 0.1f to 1), samples = 21 * w - 100)
        assertEquals(0, s.single().first)
        assertEquals(true, s.single().last + 1 <= 21 * w - 100)
    }

    @Test fun `window clip runs from the first speech to the last with 250 ms around`() {
        val pad = rate / 4
        val clip = pickWindowClip(listOf(20_000 until 30_000, 50_000 until 60_000), 100_000, rate)!!
        assertEquals((20_000 - pad) until (60_000 + pad), clip)
    }

    @Test fun `window clip is clamped to the window`() {
        assertEquals(0 until 10_000, pickWindowClip(listOf(1000 until 9000), 10_000, rate))
    }

    @Test fun `window clip keeps the earliest 12 s`() {
        val clip = pickWindowClip(listOf(10_000 until 20_000, 300_000 until 310_000), 400_000, rate)!!
        assertEquals(10_000 - rate / 4, clip.first)
        assertEquals(rate * 12, clip.count())
    }

    @Test fun `no speech gives no clip`() {
        assertNull(pickWindowClip(emptyList(), 100_000, rate))
        assertNull(pickLatestLine(emptyList(), 100_000, rate))
    }

    @Test fun `latest line is the newest group and merges gaps under 500 ms`() {
        val pad = rate / 4
        // Gap 7900 samples (< 8000) merges; gap 40000 does not.
        val segs = listOf(10_000 until 20_000, 100_000 until 110_000, 117_900 until 125_000)
        assertEquals((100_000 - pad) until (125_000 + pad), pickLatestLine(segs, 200_000, rate))
    }

    @Test fun `a gap of exactly 500 ms does not merge`() {
        val segs = listOf(10_000 until 20_000, 28_000 until 38_000)
        assertEquals((28_000 - rate / 4) until (38_000 + rate / 4), pickLatestLine(segs, 100_000, rate))
    }

    @Test fun `latest line keeps its newest 12 s`() {
        val clip = pickLatestLine(listOf(10_000 until 20_000, 25_000 until 300_000), 400_000, rate)!!
        assertEquals(300_000 + rate / 4, clip.last + 1)
        assertEquals(rate * 12, clip.count())
    }
}

package app.shiori.capture

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class VoiceLineTest {
    private val rate = 16_000

    private fun ms(n: Int) = rate * n / 1000

    private fun tone(ms: Int, amplitude: Int) =
        ShortArray(ms(ms)) { (amplitude * sin(2 * PI * 440 * it / rate)).toInt().toShort() }

    private fun quiet(ms: Int) = tone(ms, 20)

    private fun pcm(vararg parts: ShortArray) = parts.fold(ShortArray(0)) { a, b -> a + b }

    @Test fun `zeros are silent`() {
        assertTrue(isSilent(ShortArray(rate), rate))
        assertNull(pickVoiceLine(ShortArray(rate * 5), rate))
    }

    @Test fun `background hiss alone is silent`() {
        assertNull(pickVoiceLine(quiet(3000), rate))
    }

    @Test fun `speech is not silent`() {
        assertFalse(isSilent(tone(500, 8000), rate))
    }

    @Test fun `picks the burst with padding`() {
        val p = pcm(quiet(2000), tone(1000, 8000), quiet(2000))
        val r = pickVoiceLine(p, rate)!!
        assertEquals(ms(2000) - ms(150), r.first)
        assertEquals(ms(3000) + ms(150) - 1, r.last)
    }

    @Test fun `picks the most recent of two bursts`() {
        val p = pcm(quiet(1000), tone(800, 8000), quiet(2000), tone(600, 8000), quiet(1000))
        val r = pickVoiceLine(p, rate)!!
        assertTrue(r.first >= ms(3800) - ms(150))
        assertTrue(r.last <= ms(4400) + ms(150))
    }

    @Test fun `a gap under 300 ms joins the bursts`() {
        val p = pcm(quiet(1000), tone(700, 8000), quiet(200), tone(700, 8000), quiet(1000))
        val r = pickVoiceLine(p, rate)!!
        assertEquals(ms(1000) - ms(150), r.first)
        assertEquals(ms(2600) + ms(150) - 1, r.last)
    }

    @Test fun `a gap of 300 ms or more splits them`() {
        val p = pcm(quiet(1000), tone(700, 8000), quiet(400), tone(700, 8000), quiet(1000))
        val r = pickVoiceLine(p, rate)!!
        assertEquals(ms(2100) - ms(150), r.first)
    }

    @Test fun `a burst under 400 ms is skipped for an earlier one`() {
        val p = pcm(quiet(1000), tone(1000, 8000), quiet(1000), tone(200, 8000), quiet(500))
        val r = pickVoiceLine(p, rate)!!
        assertTrue(r.last < ms(2300))
    }

    @Test fun `a long burst keeps only its newest 12 seconds`() {
        val p = pcm(quiet(1000), tone(20_000, 8000), quiet(500))
        val r = pickVoiceLine(p, rate)!!
        val length = (r.last + 1 - r.first)
        assertEquals(ms(12_000) + 2 * ms(150), length)
        assertEquals(ms(21_000) + ms(150) - 1, r.last)
    }

    @Test fun `with only short blips the last 6 seconds are used`() {
        val p = pcm(quiet(9000), tone(200, 8000), quiet(4000))
        val r = pickVoiceLine(p, rate)!!
        assertEquals(p.size - ms(6000), r.first)
        assertEquals(p.size - 1, r.last)
    }

    @Test fun `a buffer shorter than the fallback is used whole`() {
        val r = pickVoiceLine(tone(100, 8000), rate)
        assertNotNull(r)
        assertEquals(0, r!!.first)
    }
}

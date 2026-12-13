package app.shiori.capture

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class VoiceClipsTest {
    private val rate = 16_000

    private fun tone(ms: Int, amplitude: Int) =
        ShortArray(rate * ms / 1000) { (amplitude * sin(2 * PI * 440 * it / rate)).toInt().toShort() }

    private class FakeDetector(private val result: (ShortArray) -> FloatArray?) : SpeechDetector {
        var calls = 0
        override fun probabilities(pcm: ShortArray): FloatArray? { calls++; return result(pcm) }
    }

    /** Speech in windows 10 until 30. */
    private fun speechAt10to30(pcm: ShortArray) =
        FloatArray((pcm.size + SPEECH_WINDOW - 1) / SPEECH_WINDOW) { if (it in 10 until 30) 0.9f else 0.05f }

    @Test fun `silent audio skips the model`() {
        val detector = FakeDetector { error("not called") }
        assertNull(VoiceClips(detector).cutLatest(ShortArray(rate * 2), rate))
        assertEquals(0, detector.calls)
    }

    @Test fun `the speech the model finds is what is cut`() {
        val pcm = tone(2000, 8000)
        val clips = VoiceClips(FakeDetector(::speechAt10to30))
        val pad = 480
        val expected = (10 * SPEECH_WINDOW - pad - rate / 4) until (30 * SPEECH_WINDOW + pad + rate / 4)
        assertEquals(expected, clips.cutLine(pcm, rate, LineOnset(0, 20 * SPEECH_WINDOW, null)))
        assertEquals(expected, clips.cutLatest(pcm, rate))
    }

    @Test fun `loud audio with no speech gives no clip`() {
        val clips = VoiceClips(FakeDetector { FloatArray((it.size + SPEECH_WINDOW - 1) / SPEECH_WINDOW) })
        assertNull(clips.cutLine(tone(2000, 8000), rate, LineOnset(0, 2000, null)))
    }

    @Test fun `without a model the loudness picker is used`() {
        val pcm = ShortArray(rate) + tone(1000, 8000) + ShortArray(rate)
        val clips = VoiceClips(FakeDetector { null })
        assertEquals(pickVoiceLine(pcm, rate), clips.cutLatest(pcm, rate))
        assertEquals(pickVoiceLine(pcm, rate), clips.cutLine(pcm, rate, LineOnset(0, pcm.size, null)))
    }

    @Test fun `without a model the loudness picker only looks until the cut-off`() {
        val pcm = ShortArray(rate) + tone(1000, 8000) + ShortArray(rate) + tone(1000, 8000) + ShortArray(rate)
        val clips = VoiceClips(FakeDetector { null })
        val cutOff = rate * 2 + rate / 2
        val first = clips.cutLine(pcm, rate, LineOnset(0, rate, cutOff))!!
        assertEquals(pickVoiceLine(pcm.copyOfRange(0, cutOff), rate), first)
        assertTrue(first.last < cutOff)
    }

    @Test fun `other sample rates use the loudness picker without asking the model`() {
        val detector = FakeDetector { error("not called") }
        val pcm = ShortArray(1000) + ShortArray(1000) { (if (it % 2 == 0) 8000 else -8000).toShort() } + ShortArray(1000)
        assertEquals(pickVoiceLine(pcm, 1000), VoiceClips(detector).cutLine(pcm, 1000, LineOnset(0, pcm.size, null)))
        assertEquals(0, detector.calls)
    }
}

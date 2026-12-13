package app.shiori.capture

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeNotNull
import org.junit.Test
import java.io.File
import java.io.IOException

class SileroSpeechDetectorTest {
    private val model = File("src/main/assets/silero/silero_vad.onnx")

    @Test fun `a model that cannot be read gives null`() {
        assertNull(SileroSpeechDetector { throw IOException("missing") }.probabilities(ShortArray(1024)))
    }

    @Test fun `the bundled model scores silence low, one probability per window`() {
        assumeNotNull(model.takeIf { it.exists() })
        val probs = try {
            SileroSpeechDetector { model.readBytes() }.probabilities(ShortArray(SPEECH_WINDOW * 10 + 5))
        } catch (e: UnsatisfiedLinkError) {
            null
        }
        // Null when the ONNX runtime has no native library for this JVM.
        assumeNotNull(probs)
        assertEquals(11, probs!!.size)
        assertTrue(probs.all { it < 0.5f })
    }
}

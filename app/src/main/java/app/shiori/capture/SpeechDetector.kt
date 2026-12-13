package app.shiori.capture

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtException
import ai.onnxruntime.OrtSession
import android.util.Log
import app.shiori.LOG_TAG
import java.io.IOException
import java.nio.FloatBuffer
import java.nio.LongBuffer

const val SPEECH_SAMPLE_RATE = 16_000

/** Tells where a buffer holds speech. Blocking: call it off the main thread. */
fun interface SpeechDetector {
    /** One speech probability per [SPEECH_WINDOW] samples of 16 kHz mono [pcm] (the last window zero-padded); null when the model can't run. */
    fun probabilities(pcm: ShortArray): FloatArray?
}

/**
 * Silero VAD v5 (snakers4/silero-vad, MIT licence) on ONNX Runtime. The model is read with [loadModel] on first use;
 * one session serves all calls, one at a time.
 */
class SileroSpeechDetector(private val loadModel: () -> ByteArray) : SpeechDetector {
    private class Loaded(val env: OrtEnvironment, val session: OrtSession)

    private var loaded: Loaded? = null
    private var unavailable = false

    @Synchronized
    override fun probabilities(pcm: ShortArray): FloatArray? {
        val model = loaded ?: load() ?: return null
        return try {
            run(model, pcm)
        } catch (e: OrtException) {
            Log.w(LOG_TAG, "speech detection failed", e); null
        }
    }

    private fun load(): Loaded? {
        if (unavailable) return null
        return try {
            val model = loadModel()
            val env = OrtEnvironment.getEnvironment()
            val options = OrtSession.SessionOptions().apply {
                setIntraOpNumThreads(1)
                setInterOpNumThreads(1)
            }
            Loaded(env, env.createSession(model, options)).also { loaded = it }
        } catch (e: OrtException) {
            Log.w(LOG_TAG, "speech model not loaded", e); unavailable = true; null
        } catch (e: IOException) {
            Log.w(LOG_TAG, "speech model not readable", e); unavailable = true; null
        }
    }

    /** The reference `OnnxWrapper` loop: 64 samples of the previous window in front of each 512, state carried on. */
    private fun run(model: Loaded, pcm: ShortArray): FloatArray {
        val windows = (pcm.size + SPEECH_WINDOW - 1) / SPEECH_WINDOW
        val probs = FloatArray(windows)
        var state = FloatArray(STATE_SIZE)
        val input = FloatArray(CONTEXT + SPEECH_WINDOW)
        OnnxTensor.createTensor(model.env, LongBuffer.wrap(longArrayOf(SPEECH_SAMPLE_RATE.toLong())), longArrayOf()).use { sr ->
            for (w in 0 until windows) {
                // The context is the tail of the previous input; the first window has zeros.
                System.arraycopy(input, SPEECH_WINDOW, input, 0, CONTEXT)
                for (i in 0 until SPEECH_WINDOW) {
                    val at = w * SPEECH_WINDOW + i
                    input[CONTEXT + i] = if (at < pcm.size) pcm[at] / 32768f else 0f
                }
                OnnxTensor.createTensor(model.env, FloatBuffer.wrap(input), longArrayOf(1, input.size.toLong())).use { x ->
                    OnnxTensor.createTensor(model.env, FloatBuffer.wrap(state), longArrayOf(2, 1, 128)).use { s ->
                        model.session.run(mapOf("input" to x, "state" to s, "sr" to sr)).use { out ->
                            probs[w] = (out.get("output").get() as OnnxTensor).floatBuffer.get(0)
                            val next = FloatArray(STATE_SIZE)
                            (out.get("stateN").get() as OnnxTensor).floatBuffer.get(next)
                            state = next
                        }
                    }
                }
            }
        }
        return probs
    }

    private companion object {
        const val CONTEXT = 64
        const val STATE_SIZE = 2 * 128
    }
}

package app.shiori.capture

import android.util.Log
import app.shiori.LOG_TAG
import java.io.File
import java.io.IOException

/** Which part of a buffer becomes the clip. */
enum class ClipPick {
    /** A window that starts when a line appeared: first speech to last. */
    WINDOW,
    /** A rolling buffer: its newest line. */
    LATEST_LINE,
}

/**
 * Turns game sound into voice-clip files: [detector] finds the speech, the energy-based [pickVoiceLine] stands in when it
 * can't run, and [AacEncoder] writes the result.
 */
class VoiceClips(private val detector: SpeechDetector) {
    /** The newest voice line of [pcm] (mono PCM16) as an .m4a at [out]; false, with no file left, when there is no speech or encoding fails. Blocking. */
    fun encodeLatestLine(pcm: ShortArray, sampleRate: Int, out: File): Boolean = encode(pcm, sampleRate, out, ClipPick.LATEST_LINE)

    /** The speech of [pcm] (one line's window) as an .m4a at [out]; false, with no file left, when there is none or encoding fails. Blocking. */
    fun encodeWindow(pcm: ShortArray, sampleRate: Int, out: File): Boolean = encode(pcm, sampleRate, out, ClipPick.WINDOW)

    internal fun cut(pcm: ShortArray, sampleRate: Int, pick: ClipPick): IntRange? {
        if (isSilent(pcm, sampleRate)) return null
        val probs = (if (sampleRate == SPEECH_SAMPLE_RATE) detector.probabilities(pcm) else null)
            ?: return pickVoiceLine(pcm, sampleRate)
        val segments = speechSegments(probs, pcm.size)
        return when (pick) {
            ClipPick.WINDOW -> pickWindowClip(segments, pcm.size, sampleRate)
            ClipPick.LATEST_LINE -> pickLatestLine(segments, pcm.size, sampleRate)
        }
    }

    private fun encode(pcm: ShortArray, sampleRate: Int, out: File, pick: ClipPick): Boolean {
        val range = cut(pcm, sampleRate, pick) ?: return false
        return try {
            AacEncoder.encode(pcm.copyOfRange(range.first, range.last + 1), sampleRate, out)
            true
        } catch (e: IOException) {
            Log.w(LOG_TAG, "game audio: encoding failed", e); out.delete(); false
        } catch (e: IllegalStateException) {
            Log.w(LOG_TAG, "game audio: encoding failed", e); out.delete(); false
        } catch (e: IllegalArgumentException) {
            Log.w(LOG_TAG, "game audio: encoding failed", e); out.delete(); false
        }
    }
}

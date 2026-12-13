package app.shiori.capture

import android.util.Log
import app.shiori.LOG_TAG
import java.io.File
import java.io.IOException

/**
 * Turns game sound into voice-clip files: [detector] finds the speech, the energy-based [pickVoiceLine] stands in when it
 * can't run, and [AacEncoder] writes the result.
 */
class VoiceClips(private val detector: SpeechDetector) {
    /** The newest voice line of [pcm] (mono PCM16) as an .m4a at [out]; false, with no file left, when there is no speech or encoding fails. Blocking. */
    fun encodeLatestLine(pcm: ShortArray, sampleRate: Int, out: File): Boolean = encode(pcm, sampleRate, out) { cutLatest(pcm, sampleRate) } != null

    /** The voice of the backlog line whose voice starts in [onset] within [pcm] as an .m4a at [out]; the samples it took, or null, with no file left, when it has none or encoding fails. Blocking. */
    fun encodeLine(pcm: ShortArray, sampleRate: Int, onset: LineOnset, out: File): IntRange? =
        encode(pcm, sampleRate, out) { cutLine(pcm, sampleRate, onset) }

    internal fun cutLatest(pcm: ShortArray, sampleRate: Int): IntRange? {
        if (isSilent(pcm, sampleRate)) return null
        val segments = segments(pcm, sampleRate) ?: return pickVoiceLine(pcm, sampleRate)
        return pickLatestLine(segments, pcm.size, sampleRate)
    }

    internal fun cutLine(pcm: ShortArray, sampleRate: Int, onset: LineOnset): IntRange? {
        if (isSilent(pcm, sampleRate)) return null
        val segments = segments(pcm, sampleRate) ?: return loudestInOnsetSpan(pcm, sampleRate, onset)
        return pickLineClip(segments, pcm.size, sampleRate, onset).also { picked ->
            fun ms(s: Int) = s * 1000L / sampleRate
            Log.i(
                LOG_TAG,
                "game audio: line clip span=${ms(pcm.size)}ms onset=${ms(onset.from)}..${ms(onset.to)} " +
                    "cut=${onset.cutOff?.let(::ms)} speech=${segments.joinToString { "${ms(it.first)}-${ms(it.last + 1)}" }} " +
                    "picked=${picked?.let { "${ms(it.first)}-${ms(it.last + 1)}" }}",
            )
        }
    }

    private fun segments(pcm: ShortArray, sampleRate: Int): List<IntRange>? {
        val probs = (if (sampleRate == SPEECH_SAMPLE_RATE) detector.probabilities(pcm) else null) ?: return null
        return speechSegments(probs, pcm.size)
    }

    /** Without the model: the loudness pick over the part of [pcm] from the start of the onset window to the cut-off. */
    private fun loudestInOnsetSpan(pcm: ShortArray, sampleRate: Int, onset: LineOnset): IntRange? {
        val from = onset.from.coerceIn(0, pcm.size)
        val to = (onset.cutOff ?: pcm.size).coerceIn(from, pcm.size)
        val r = pickVoiceLine(pcm.copyOfRange(from, to), sampleRate) ?: return null
        return (from + r.first)..(from + r.last)
    }

    private fun encode(pcm: ShortArray, sampleRate: Int, out: File, pick: () -> IntRange?): IntRange? {
        val range = pick() ?: return null
        return if (write(pcm.copyOfRange(range.first, range.last + 1), sampleRate, out)) range else null
    }

    /** All of [pcm] as an .m4a at [out]; false, with no file left, when encoding fails. Blocking. */
    fun encodeAll(pcm: ShortArray, sampleRate: Int, out: File): Boolean = write(pcm, sampleRate, out)

    private fun write(pcm: ShortArray, sampleRate: Int, out: File): Boolean = try {
        AacEncoder.encode(pcm, sampleRate, out)
        true
    } catch (e: IOException) {
        Log.w(LOG_TAG, "game audio: encoding failed", e); out.delete(); false
    } catch (e: IllegalStateException) {
        Log.w(LOG_TAG, "game audio: encoding failed", e); out.delete(); false
    } catch (e: IllegalArgumentException) {
        Log.w(LOG_TAG, "game audio: encoding failed", e); out.delete(); false
    }
}

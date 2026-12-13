package app.shiori.capture

import kotlin.math.max
import kotlin.math.min

/** Samples per model window at 16 kHz. */
const val SPEECH_WINDOW = 512

/** Segment-detection tuning; the defaults are those of Silero VAD's `get_speech_timestamps` (16 kHz). */
data class SpeechParams(
    val sampleRate: Int = 16_000,
    val threshold: Float = 0.5f,
    /** Speech ends only once the probability falls below this. */
    val negThreshold: Float = max(threshold - 0.15f, 0.01f),
    val minSpeechMs: Int = 250,
    val minSilenceMs: Int = 100,
    val padMs: Int = 30,
)

/**
 * The speech ranges (sample indices, end exclusive) of a buffer of [sampleCount] samples from its per-window speech
 * probabilities [probs]: a port of `get_speech_timestamps` in snakers4/silero-vad (utils_vad.py) without the
 * max-speech-duration splitting, which callers do by capping the clip length.
 */
fun speechSegments(probs: FloatArray, sampleCount: Int, params: SpeechParams = SpeechParams()): List<IntRange> {
    val minSpeech = params.sampleRate * params.minSpeechMs / 1000
    val minSilence = params.sampleRate * params.minSilenceMs / 1000
    val pad = params.sampleRate * params.padMs / 1000

    val starts = ArrayList<Int>()
    val ends = ArrayList<Int>()
    var triggered = false
    var start = 0
    var tempEnd = 0 // where the current quiet stretch inside speech began; 0 = none

    for (i in probs.indices) {
        val cur = SPEECH_WINDOW * i
        val p = probs[i]
        if (p >= params.threshold && tempEnd != 0) tempEnd = 0
        if (p >= params.threshold && !triggered) {
            triggered = true
            start = cur
            continue
        }
        if (p < params.negThreshold && triggered) {
            if (tempEnd == 0) tempEnd = cur
            if (cur - tempEnd < minSilence) continue
            if (tempEnd - start > minSpeech) { starts += start; ends += tempEnd }
            triggered = false
            tempEnd = 0
        }
    }
    if (triggered && sampleCount - start > minSpeech) { starts += start; ends += sampleCount }

    // Pad each side; where two segments are closer than two pads, they split the gap.
    for (i in starts.indices) {
        if (i == 0) starts[0] = max(0, starts[0] - pad)
        if (i != starts.lastIndex) {
            val gap = starts[i + 1] - ends[i]
            if (gap < 2 * pad) {
                ends[i] += gap / 2
                starts[i + 1] = max(0, starts[i + 1] - gap / 2)
            } else {
                ends[i] = min(sampleCount, ends[i] + pad)
                starts[i + 1] = max(0, starts[i + 1] - pad)
            }
        } else {
            ends[i] = min(sampleCount, ends[i] + pad)
        }
    }
    return starts.indices.map { starts[it] until ends[it] }
}

/** Padding a clip gets on each side of its speech, and the length it never exceeds. */
private const val CLIP_PAD_MS = 250
private const val CLIP_MAX_MS = 12_000
/** Speech segments closer than this belong to one line. */
private const val LINE_GAP_MS = 500

private fun padded(from: Int, to: Int, sampleCount: Int, sampleRate: Int): IntRange {
    val pad = sampleRate * CLIP_PAD_MS / 1000
    return max(0, from - pad) until min(sampleCount, to + pad)
}

/**
 * Where a line's voice may start in an extracted span (sample indices): between [from] and [to] inclusive, and the
 * [cutOff] from which the next line's voice may start (null while there is no next line).
 */
data class LineOnset(val from: Int, val to: Int, val cutOff: Int?)

/** Without the next line to bound it, speech this far apart is taken for another line's. */
private const val ONSET_GAP_NO_CUTOFF_MS = 1_500

/**
 * The clip of one backlog line from the speech [segments] of a span of [sampleCount] samples: it starts at the first
 * segment that starts inside [onset], so a line without voice never takes the tail of the previous line's. With a
 * cut-off it runs through every following segment that starts before it, however long the pauses (one subtitle often
 * holds two sentences with a dramatic pause between); without one, through segments less than
 * [ONSET_GAP_NO_CUTOFF_MS] apart. The last one kept is kept whole. Padded 250 ms each side, at most 12 s from the start.
 * Null when no segment starts in the window.
 */
fun pickLineClip(segments: List<IntRange>, sampleCount: Int, sampleRate: Int, onset: LineOnset): IntRange? {
    val latestStart = onset.cutOff?.let { minOf(onset.to, it - 1) } ?: onset.to
    val first = segments.indexOfFirst { it.first in onset.from..latestStart }
    if (first < 0) return null
    val gap = sampleRate * ONSET_GAP_NO_CUTOFF_MS / 1000
    var last = first
    while (last + 1 < segments.size) {
        val next = segments[last + 1]
        if (onset.cutOff != null) {
            if (next.first >= onset.cutOff) break
        } else if (next.first - (segments[last].last + 1) >= gap) break
        last++
    }
    val clip = padded(segments[first].first, segments[last].last + 1, sampleCount, sampleRate)
    val max = sampleRate * CLIP_MAX_MS / 1000
    return if (clip.count() > max) clip.first until clip.first + max else clip
}

/**
 * The newest line of a rolling buffer: the last run of segments with gaps under 500 ms, padded, at most 12 s ending at
 * the line's end (its newest part). Null when there is no speech.
 */
fun pickLatestLine(segments: List<IntRange>, sampleCount: Int, sampleRate: Int): IntRange? {
    if (segments.isEmpty()) return null
    val gap = sampleRate * LINE_GAP_MS / 1000
    var first = segments.last().first
    for (i in segments.lastIndex - 1 downTo 0) {
        if (first - (segments[i].last + 1) >= gap) break
        first = segments[i].first
    }
    val clip = padded(first, segments.last().last + 1, sampleCount, sampleRate)
    val max = sampleRate * CLIP_MAX_MS / 1000
    return if (clip.count() > max) (clip.last + 1 - max) until clip.last + 1 else clip
}

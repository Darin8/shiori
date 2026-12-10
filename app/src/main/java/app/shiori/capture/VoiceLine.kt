package app.shiori.capture

import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Voice-line detection tuning; the defaults suit 16 kHz game audio. */
data class VoiceLineParams(
    val frameMs: Int = 20,
    /** The noise floor is this percentile of the frame energies, the speech level the [speechPercentile]. */
    val floorPercentile: Double = 0.20,
    val speechPercentile: Double = 0.90,
    /** Threshold = floor + k * (speech - floor). */
    val k: Double = 0.25,
    /** Below this RMS (of 32768) a frame is silence however the percentiles fall; also the "all silence" test. */
    val minRms: Double = 100.0,
    val mergeGapMs: Int = 300,
    val minLengthMs: Int = 400,
    val maxLengthMs: Int = 12_000,
    val paddingMs: Int = 150,
    val fallbackMs: Int = 6_000,
)

/** RMS per frame; a trailing partial frame is dropped. */
internal fun frameRms(pcm: ShortArray, frameSize: Int): DoubleArray = DoubleArray(pcm.size / frameSize) { f ->
    var sum = 0.0
    for (i in f * frameSize until (f + 1) * frameSize) sum += pcm[i].toDouble() * pcm[i]
    sqrt(sum / frameSize)
}

private fun percentile(sorted: DoubleArray, p: Double): Double = sorted[((sorted.size - 1) * p).toInt()]

/** True when no frame of [pcm] reaches [VoiceLineParams.minRms]: a game that blocks capture records zeros. */
fun isSilent(pcm: ShortArray, sampleRate: Int, params: VoiceLineParams = VoiceLineParams()): Boolean =
    frameRms(pcm, sampleRate * params.frameMs / 1000).none { it >= params.minRms }

/**
 * The sample range of the most recent voice line in [pcm] (mono PCM16, oldest first), or null when the buffer is silent.
 *
 * A line is a run of frames above an adaptive threshold; runs less than [VoiceLineParams.mergeGapMs] apart join, runs
 * shorter than [VoiceLineParams.minLengthMs] are dropped, and a run longer than [VoiceLineParams.maxLengthMs] keeps its
 * newest part. With no qualifying run the last [VoiceLineParams.fallbackMs] of the buffer is returned.
 */
fun pickVoiceLine(pcm: ShortArray, sampleRate: Int, params: VoiceLineParams = VoiceLineParams()): IntRange? {
    val frameSize = sampleRate * params.frameMs / 1000
    val rms = frameRms(pcm, frameSize)
    if (rms.none { it >= params.minRms }) return null

    val sorted = rms.sortedArray()
    val floor = percentile(sorted, params.floorPercentile)
    val speech = percentile(sorted, params.speechPercentile)
    val threshold = max(floor + params.k * (speech - floor), params.minRms)

    val mergeGap = params.mergeGapMs / params.frameMs
    val minFrames = params.minLengthMs / params.frameMs
    val maxFrames = params.maxLengthMs / params.frameMs

    // Runs of active frames as [first, last], merged across short gaps.
    val runs = ArrayList<IntArray>()
    for (f in rms.indices) {
        if (rms[f] < threshold) continue
        val last = runs.lastOrNull()
        if (last != null && f - last[1] - 1 < mergeGap) last[1] = f else runs += intArrayOf(f, f)
    }
    val run = runs.lastOrNull { it[1] - it[0] + 1 >= minFrames }
        ?: return max(0, pcm.size - sampleRate * params.fallbackMs / 1000) until pcm.size
    val first = max(run[0], run[1] + 1 - maxFrames)
    val padding = sampleRate * params.paddingMs / 1000
    val start = max(0, first * frameSize - padding)
    val end = min(pcm.size, (run[1] + 1) * frameSize + padding)
    return start until end
}

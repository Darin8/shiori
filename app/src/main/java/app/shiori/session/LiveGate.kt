package app.shiori.session

import android.graphics.Bitmap
import app.shiori.ocr.Box
import app.shiori.ocr.ChangeTuning
import app.shiori.ocr.bitmapLuma
import app.shiori.ocr.meanAbsDiff

/** Live pacing. A pass takes ~190 ms (capture, detection) when nothing is new, so the pause bounds the idle CPU. */
object LiveTuning {
    /** Pause after a pass while text is on screen: the next line is seen within about half a second, which bounds how well a voice clip can be matched to its line. */
    const val PAUSE_MS = 250L

    /** Pause once [IDLE_AFTER] passes in a row found no text at all (gameplay, a scene between lines). */
    const val IDLE_PAUSE_MS = 1000L

    /** Passes without text before the longer pause. A line staying up while its voice plays doesn't count: the next one must still be caught at once. */
    const val IDLE_AFTER = 10
}

/** The pause after each live pass: [LiveTuning.PAUSE_MS], lengthening to [LiveTuning.IDLE_PAUSE_MS] while no text is on screen. */
class LivePacer {
    private var idle = 0

    /** Records a finished pass ([textShown]: text is on screen after it) and returns the pause before the next one. */
    fun after(textShown: Boolean): Long {
        idle = if (textShown) 0 else idle + 1
        return if (idle >= LiveTuning.IDLE_AFTER) LiveTuning.IDLE_PAUSE_MS else LiveTuning.PAUSE_MS
    }
}

/** True when both thumbnail sets have the same shape and each pair differs by at most [threshold] (mean luma, 0..255). */
internal fun sameThumbs(a: List<ByteArray>, b: List<ByteArray>, threshold: Float = ChangeTuning.REGION_MAD): Boolean =
    a.size == b.size && a.indices.all { meanAbsDiff(a[it], b[it]) <= threshold }

/**
 * Tells a live pass whether the watched area looks the same as in the last pass that was acted on, so detection can be
 * skipped on a static screen. The baseline moves only on [commit]: a pass that was dropped before it showed anything
 * must find the same change again. [signature] is injectable for tests.
 */
class LiveGate(private val signature: (Bitmap, List<Box>) -> List<ByteArray> = ::lumaSignature) {
    private var baseline: List<ByteArray>? = null
    private var candidate: List<ByteArray>? = null

    /** True when [frame] over [regions] (none: the whole frame) matches the baseline within the noise threshold. */
    @Synchronized
    fun unchanged(frame: Bitmap, regions: List<Box>): Boolean {
        val sig = signature(frame, regions)
        candidate = sig
        return baseline?.let { sameThumbs(it, sig) } == true
    }

    /** The pass that last called [unchanged] was acted on: its frame becomes the baseline. */
    @Synchronized
    fun commit() {
        baseline = candidate
    }

    /** Forget the baseline: the next pass runs in full (game change, overlay cleared, hotkey read). */
    @Synchronized
    fun reset() {
        baseline = null
        candidate = null
    }
}

/** One luma thumbnail per region, or one of the whole frame; text in a thin dialogue strip changes it well past noise. */
internal fun lumaSignature(frame: Bitmap, regions: List<Box>): List<ByteArray> {
    val luma = bitmapLuma(frame)
    val whole = regions.isEmpty()
    val boxes = if (whole) listOf(Box(0f, 0f, frame.width.toFloat(), frame.height.toFloat())) else regions
    val cols = if (whole) WHOLE_COLS else ChangeTuning.REGION_COLS
    val maxRows = if (whole) WHOLE_MAX_ROWS else ChangeTuning.REGION_MAX_ROWS
    return boxes.map {
        val rows = (cols * it.height / maxOf(1f, it.width)).toInt().coerceIn(1, maxRows)
        luma.thumb(it, cols, rows)
    }
}

/** A whole screen needs a finer grid than a region, or one changed dialogue line is lost in the average. */
private const val WHOLE_COLS = 128
private const val WHOLE_MAX_ROWS = 72

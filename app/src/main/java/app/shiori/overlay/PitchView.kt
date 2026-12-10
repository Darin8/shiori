package app.shiori.overlay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.view.View
import app.shiori.dict.pitchPattern

/**
 * One pitch pattern as Yomitan's text notation: the reading with a line over the high morae, a short drop mark after the
 * accent mora, and the number in brackets ("はし [2]").
 */
class PitchView(
    context: Context,
    reading: String,
    private val position: Int,
    textColor: Int,
    numberColor: Int,
    typeface: Typeface,
    textSizePx: Float,
) : View(context) {
    private val morae = pitchPattern(reading, position)
    private val label = "[$position]"
    private val density = context.resources.displayMetrics.density

    private val kana = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = textColor; this.typeface = typeface; textSize = textSizePx }
    private val number = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = numberColor; this.typeface = typeface; textSize = textSizePx * 0.85f }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = textColor
        strokeWidth = (1.5f * density).coerceAtLeast(1f)
        strokeCap = Paint.Cap.BUTT
    }
    private val widths = morae.map { kana.measureText(it.text) }
    private val gap = 5f * density
    private val lineInset = 3f * density
    private val fm = kana.fontMetrics

    init {
        contentDescription = "Pitch accent ${morae.joinToString("") { it.text }}, $label"
    }

    override fun onMeasure(w: Int, h: Int) {
        val width = widths.sum() + gap + number.measureText(label)
        setMeasuredDimension(width.toInt() + 1, (fm.descent - fm.ascent + lineInset).toInt())
    }

    override fun onDraw(c: Canvas) {
        val baseline = lineInset - fm.ascent
        val overline = line.strokeWidth / 2
        var x = 0f
        var runStart = -1f
        var dropX = -1f
        morae.forEachIndexed { i, m ->
            c.drawText(m.text, x, baseline, kana)
            val right = x + widths[i]
            if (m.high) {
                if (runStart < 0) runStart = x
                if (i == position - 1) dropX = right
            }
            val runEnds = runStart >= 0 && (!m.high || i == morae.lastIndex)
            if (runEnds) {
                val end = if (m.high) right else x
                c.drawLine(runStart, overline, end, overline, line)
                runStart = -1f
            }
            x = right
        }
        if (dropX >= 0 && position > 0) c.drawLine(dropX, overline, dropX, overline + (fm.descent - fm.ascent) * 0.35f, line)
        c.drawText(label, x + gap, baseline, number)
    }
}

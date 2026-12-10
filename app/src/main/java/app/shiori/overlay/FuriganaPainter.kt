package app.shiori.overlay

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import app.shiori.ui.SumiPalette

/**
 * Draws readings beside OCR text on a translucent backing so they read over any game art: above horizontal lines, to
 * the right of vertical ones (one upright kana per step). Frame pixels become view pixels through the [FrameMap].
 */
internal class FuriganaPainter(private val dp: Float, palette: SumiPalette) {
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = palette.onSurface }
    private val backing = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = palette.withAlpha(palette.surface, BACKING_ALPHA) }
    private val rect = RectF()

    fun draw(c: Canvas, marks: List<RubyMark>, map: FrameMap) {
        for (m in marks) {
            val b = map.toView(m.box)
            // Detector boxes sit left of the glyphs; the highlight shifts the same 2dp.
            val cx = b.centerX + 2 * dp
            val scale = if (m.vertical) map.toViewX(1f) - map.toViewX(0f) else map.toViewY(1f) - map.toViewY(0f)
            val thickness = m.thickness * scale
            val extent = if (m.vertical) b.height else b.width
            val size = rubyTextSize(thickness, extent, m.reading.length, MIN_SIZE_DP * dp)
            text.textSize = size
            val fm = text.fontMetrics
            val pad = 0.15f * size
            val gap = 0.04f * thickness
            if (m.vertical) {
                val left = b.right + 2 * dp + gap
                val span = size * m.reading.length
                val top = b.centerY - span / 2f
                rect.set(left, top - pad, left + size + 2 * pad, top + span + pad)
                c.drawRoundRect(rect, pad * 2, pad * 2, backing)
                text.textAlign = Paint.Align.CENTER
                m.reading.forEachIndexed { i, ch ->
                    val baseline = top + size * i + size / 2f - (fm.ascent + fm.descent) / 2f
                    c.drawText(ch.toString(), left + pad + size / 2f, baseline, text)
                }
            } else {
                val w = text.measureText(m.reading)
                val bottom = b.top - gap
                rect.set(cx - w / 2f - pad, bottom - (fm.descent - fm.ascent) - pad, cx + w / 2f + pad, bottom)
                c.drawRoundRect(rect, pad * 2, pad * 2, backing)
                text.textAlign = Paint.Align.CENTER
                c.drawText(m.reading, cx, bottom - pad / 2f - fm.descent, text)
            }
        }
    }

    private companion object {
        const val BACKING_ALPHA = 0.78f
        /** Smallest reading size that stays legible on a phone screen. */
        const val MIN_SIZE_DP = 9f
    }
}

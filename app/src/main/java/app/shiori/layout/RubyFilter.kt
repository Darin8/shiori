package app.shiori.layout

import app.shiori.ocr.OcrLine
import kotlin.math.max
import kotlin.math.min

/** A ruby line is at most this fraction of its base line's thickness (line height; width when vertical). */
private const val MAX_THICKNESS_RATIO = 0.65f

/** Share of the shorter line's length that must lie alongside the other line. */
private const val MIN_ALONG_OVERLAP = 0.5f

/** How far a ruby line may poke into its base line's box, as a fraction of its own thickness. */
private const val MAX_INTRUSION = 0.5f

/** Largest gap between a ruby line and its base line, as a fraction of the base thickness. */
private const val MAX_GAP = 0.75f

/**
 * Removes furigana that the detector read as separate lines: a line of kana (stray punctuation allowed, since small
 * readings over a moving background often come back with 「, 、 or : in them) much thinner than a kanji line of the
 * same orientation that it sits directly above (horizontal) or to the right of (vertical) and overlaps along the
 * reading direction. Kept lines keep their order.
 */
fun dropRuby(lines: List<OcrLine>): List<OcrLine> {
    if (lines.size < 2) return lines
    val bases = lines.filter { l -> l.text.any(::isKanjiChar) }
    return lines.filterNot { r -> isKanaOnly(r.text) && bases.any { b -> b !== r && annotates(r, b) } }
}

/** Kana with stray punctuation; 一 right after kana counts as kana, since a small ー in a reading is often read as 一. */
internal fun isKanaOnly(text: String) = text.any(::isKanaChar) && text.indices.none { i ->
    val c = text[i]
    val misreadBar = c == '一' && i > 0 && isKanaChar(text[i - 1])
    !misreadBar && (isKanjiChar(c) || c.isLetterOrDigit() && !isKanaChar(c))
}

private fun thickness(l: OcrLine) = if (l.vertical) l.box.width else l.box.height

private fun annotates(ruby: OcrLine, base: OcrLine): Boolean {
    if (ruby.vertical != base.vertical) return false
    val tr = thickness(ruby)
    val tb = thickness(base)
    if (tr <= 0f || tb <= 0f || tr > MAX_THICKNESS_RATIO * tb) return false
    val r = ruby.box
    val b = base.box
    val along: Float
    val gap: Float
    if (ruby.vertical) {
        along = min(min(r.bottom, b.bottom) - max(r.top, b.top), min(r.height, b.height))
        gap = r.left - b.right
    } else {
        along = min(min(r.right, b.right) - max(r.left, b.left), min(r.width, b.width))
        gap = b.top - r.bottom
    }
    val shorter = if (ruby.vertical) min(r.height, b.height) else min(r.width, b.width)
    return shorter > 0f && along >= MIN_ALONG_OVERLAP * shorter && gap >= -MAX_INTRUSION * tr && gap <= MAX_GAP * tb
}

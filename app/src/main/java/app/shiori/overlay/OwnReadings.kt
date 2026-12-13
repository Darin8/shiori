package app.shiori.overlay

import app.shiori.layout.isKanaChar
import app.shiori.layout.isKanaOnly
import app.shiori.ocr.Box
import app.shiori.ocr.OcrLine

/**
 * Where the reading drawn for [m] sits, in frame pixels: a band above a horizontal word, right of a vertical one. Generous
 * on purpose; it only ever removes kana-only text.
 */
internal fun readingBand(m: RubyMark): Box {
    val t = m.thickness
    return if (m.vertical) Box(m.box.right - 0.25f * t, m.box.top - t, m.box.right + 1.2f * t, m.box.bottom + t)
    else Box(m.box.left - t, m.box.top - 1.2f * t, m.box.right + t, m.box.top + 0.25f * t)
}

/**
 * [lines] without the readings Shiori itself drew over the game: screen capture sees the overlay, so a pass would
 * otherwise read back the readings of the previous pass, often after the game's own line is gone. A line goes only when
 * it lies where readings were drawn and its kana are mostly those readings' kana, so a line of the game's own kana that
 * happens to sit there (the first line of a two-line subtitle) stays.
 */
fun dropOwnReadings(lines: List<OcrLine>, drawn: List<RubyMark>): List<OcrLine> {
    if (drawn.isEmpty()) return lines
    val bands = drawn.map { it to readingBand(it) }
    return lines.filterNot { line ->
        if (!isKanaOnly(line.text)) return@filterNot false
        val here = bands.filter { (m, band) ->
            if (m.vertical) line.box.centerX in band.left..band.right && line.box.bottom >= band.top && line.box.top <= band.bottom
            else line.box.centerY in band.top..band.bottom && line.box.right >= band.left && line.box.left <= band.right
        }
        here.isNotEmpty() && mostlyFrom(line.text.filter(::isKanaChar), here.joinToString("") { it.first.reading })
    }
}

/** Share of a read's kana that must be found among the drawn readings' kana (OCR misreads the rest). */
private const val READING_MATCH = 0.7f

/** Whether at least [READING_MATCH] of [kana] can be matched, character by character, against [readings]. */
private fun mostlyFrom(kana: String, readings: String): Boolean {
    if (kana.isEmpty()) return false
    val left = readings.groupingBy { it }.eachCount().toMutableMap()
    val matched = kana.count { c -> (left[c] ?: 0).let { n -> if (n > 0) { left[c] = n - 1; true } else false } }
    return matched >= kana.length * READING_MATCH
}

package app.shiori.overlay

import app.shiori.layout.isKanaChar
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
 * otherwise read back the readings of the previous pass, often after the game's own line is gone.
 */
fun dropOwnReadings(lines: List<OcrLine>, drawn: List<RubyMark>): List<OcrLine> {
    if (drawn.isEmpty()) return lines
    val bands = drawn.map { it to readingBand(it) }
    return lines.filterNot { line ->
        line.text.isNotEmpty() && line.text.all { isKanaChar(it) } && bands.any { (m, band) ->
            if (m.vertical) line.box.centerX in band.left..band.right && line.box.bottom >= band.top && line.box.top <= band.bottom
            else line.box.centerY in band.top..band.bottom && line.box.right >= band.left && line.box.left <= band.right
        }
    }
}

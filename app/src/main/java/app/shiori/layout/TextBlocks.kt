package app.shiori.layout

import app.shiori.ocr.OcrLine
import kotlin.math.roundToInt

/** A block of OCR lines that reads as one unit (a dialogue box, a bubble, a menu item), in reading order. */
data class TextBlock(
    /** Indices into the lines passed to [TextBlocks.of], in reading order. */
    val lineIndices: List<Int>,
    /** The lines joined for translation: no separator for Japanese (`今日はいい天気`, not `今日は いい天気`). */
    val text: String,
)

/**
 * Lines → blocks, the way PlayTranslate builds its translation units: [FlowGraphStrategy] proposes the groups, then
 * each group's lines are put in reading order (PlayTranslate's `readingOrderIndices`/`rowBands`) and joined.
 *
 * Note that PlayTranslate tunes its constants on glyph-tight line boxes; Shiori's detector boxes may carry a little
 * padding, which reads as slightly larger em sizes. Re-measure before retuning anything here.
 */
object TextBlocks {
    private val strategy = FlowGraphStrategy()

    fun of(lines: List<OcrLine>, frameWidth: Int, sourceLang: String = "ja"): List<TextBlock> {
        if (lines.isEmpty()) return emptyList()
        val regions = lines.mapIndexed { i, l ->
            RecognizedRegion(
                text = l.text,
                box = RegionBox(Rect(l.box.left.roundToInt(), l.box.top.roundToInt(), l.box.right.roundToInt(), l.box.bottom.roundToInt())),
                orientation = if (l.vertical) TextOrientation.VERTICAL else TextOrientation.HORIZONTAL,
                index = i,
            )
        }
        val spaced = sourceLang !in setOf("ja", "zh", "zh-TW", "th")
        val ctx = GroupingContext(sourceLang, frameWidth.toFloat(), rtl = false, spacedScript = spaced, logDecisions = false)
        val join = if (spaced) " " else ""
        return strategy.group(regions, ctx).map { g ->
            val vertical = g.regions.count { it.orientation == TextOrientation.VERTICAL } > g.regions.size / 2
            val ordered = readingOrderIndices(g.regions.map { it.box.bounds }, vertical).map { g.regions[it] }
            TextBlock(ordered.map { it.index }, ordered.joinToString(join) { it.text.trim() }.trim())
        }
    }

    /** The block holding line [lineIndex], or a one-line block when grouping dropped it (no source-script text). */
    fun around(lines: List<OcrLine>, lineIndex: Int, frameWidth: Int, sourceLang: String = "ja"): TextBlock =
        of(lines, frameWidth, sourceLang).firstOrNull { lineIndex in it.lineIndices }
            ?: TextBlock(listOf(lineIndex), lines[lineIndex].text)

    /** Rows top-to-bottom (columns right-to-left when vertical), then along the row. PlayTranslate's `rowBands`. */
    internal fun readingOrderIndices(boxes: List<Rect>, vertical: Boolean): List<Int> {
        if (boxes.isEmpty()) return emptyList()
        val order = if (vertical) boxes.indices.sortedByDescending { boxes[it].right } else boxes.indices.sortedBy { boxes[it].top }
        val rows = mutableListOf<MutableList<Int>>()
        var bandLo = 0
        var bandHi = 0
        for (i in order) {
            val b = boxes[i]
            val lo = if (vertical) b.left else b.top
            val hi = if (vertical) b.right else b.bottom
            val join = rows.isNotEmpty() && run {
                val overlap = minOf(bandHi, hi) - maxOf(bandLo, lo)
                val minExtent = minOf(bandHi - bandLo, hi - lo)
                minExtent > 0 && overlap >= 0.5f * minExtent
            }
            if (join) {
                rows.last() += i
                bandLo = minOf(bandLo, lo); bandHi = maxOf(bandHi, hi)
            } else {
                rows += mutableListOf(i)
                bandLo = lo; bandHi = hi
            }
        }
        return rows.flatMap { idxs -> if (vertical) idxs.sortedBy { boxes[it].top } else idxs.sortedBy { boxes[it].left } }
    }
}

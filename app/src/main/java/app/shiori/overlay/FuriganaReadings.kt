package app.shiori.overlay

import app.shiori.anki.isKnownWord
import app.shiori.backlog.MIN_MISSED_PART
import app.shiori.backlog.sameLine
import app.shiori.backlog.textKey
import app.shiori.dict.Lookup
import app.shiori.layout.isKanaChar
import app.shiori.layout.isKanjiChar
import app.shiori.ocr.Box
import app.shiori.ocr.OcrLine
import kotlin.math.max
import kotlin.math.min

/** The headword a lookup found at a position: [matched] is the text as written, [expression] its dictionary form. */
data class HeadwordMatch(val matched: String, val expression: String, val reading: String)

/** A [reading] to draw over the characters [start, end) of a line's text. */
data class RubyRun(val start: Int, val end: Int, val reading: String)

/** A reading placed on the screen: [box] is the union of its characters' boxes in frame pixels, [thickness] the line's. */
data class RubyMark(val reading: String, val box: Box, val vertical: Boolean, val thickness: Float)

/**
 * A line's readings as drawn over the game, held until that line changes. [votes] counts how often each text was read
 * for it, so the readings follow the text read most often rather than a misread first one.
 */
class HeldReadings(val line: OcrLine, val marks: List<RubyMark>, val votes: Map<String, Int> = mapOf(textKey(line.text) to 1))

/** A line that needs readings, with the votes it carries over from the readings it replaces. */
class PendingReadings(val line: OcrLine, val votes: Map<String, Int> = mapOf(textKey(line.text) to 1))

/** Share of the smaller box two reads must overlap to be the same line in the same place. */
private const val SAME_PLACE = 0.6f

/**
 * Which of [held] still belong to one of [lines], and which lines need readings of their own. Each pass reads a line
 * with slightly different boxes and sometimes a misread character; redrawing every time made readings flicker and
 * shift, so the same line read again in the same place keeps the readings already drawn. They are redone only when
 * another text has now been read more often than the one they were made for, or a fuller read shows a part detection
 * had missed. Held readings whose line is gone are dropped, so none stay over empty space.
 */
fun carryReadings(held: List<HeldReadings>, lines: List<OcrLine>): Pair<List<HeldReadings>, List<PendingReadings>> {
    val left = held.toMutableList()
    val kept = ArrayList<HeldReadings>()
    val fresh = ArrayList<PendingReadings>()
    for (line in lines) {
        val key = textKey(line.text)
        val match = left.firstOrNull { h ->
            val old = textKey(h.line.text)
            overlapShare(h.line.box, line.box) >= SAME_PLACE && sameLine(old, key) && key.length < old.length + MIN_MISSED_PART
        }
        if (match == null) {
            fresh += PendingReadings(line)
            continue
        }
        left.remove(match)
        val votes = match.votes + (key to (match.votes[key] ?: 0) + 1)
        val shownVotes = votes[textKey(match.line.text)] ?: 0
        if ((votes[key] ?: 0) > shownVotes) fresh += PendingReadings(line, votes)
        else kept += HeldReadings(match.line, match.marks, votes)
    }
    return kept to fresh
}

/** Overlap of [a] and [b] as a share of the smaller one's area. */
private fun overlapShare(a: Box, b: Box): Float {
    val w = min(a.right, b.right) - max(a.left, b.left)
    val h = min(a.bottom, b.bottom) - max(a.top, b.top)
    if (w <= 0f || h <= 0f) return 0f
    val smaller = min(a.width * a.height, b.width * b.height)
    return if (smaller <= 0f) 0f else w * h / smaller
}

/** Reading size relative to the line thickness. */
private const val FILL = 0.45f

/** How far ahead of a kana position a kanji can still belong to the same word. */
private const val LOOKAHEAD = 16

/**
 * Reading runs for [text]: at each position that can start a word with kanji, [match] gives the longest dictionary
 * match, whose reading goes over the kanji only; the scan then continues after the match. Kana-only matches get nothing.
 */
fun rubyRuns(text: String, isKnown: (HeadwordMatch) -> Boolean = { false }, match: (Int) -> HeadwordMatch?): List<RubyRun> {
    val runs = ArrayList<RubyRun>()
    var i = 0
    while (i < text.length) {
        val m = if (kanjiMayStartAt(text, i)) match(i) else null
        if (m == null || m.matched.isEmpty()) {
            i++
            continue
        }
        if (!isKnown(m)) for (r in alignReading(m)) runs += RubyRun(i + r.start, i + r.end, r.reading)
        i += m.matched.length
    }
    return runs
}

/** True when the word starting at [i] could contain kanji: the char is one, or kanji follows within the same kana/kanji run. */
private fun kanjiMayStartAt(text: String, i: Int): Boolean {
    for (j in i until min(text.length, i + LOOKAHEAD)) {
        val c = text[j]
        if (isKanjiChar(c)) return true
        if (!isKanaChar(c)) return false
    }
    return false
}

/**
 * The reading segments of [m]'s headword that still line up with the text as written. An inflected form keeps its
 * stem's reading (食べた gets た over 食) and loses the rest once the endings differ.
 */
internal fun alignReading(m: HeadwordMatch): List<RubyRun> {
    val out = ArrayList<RubyRun>()
    var pos = 0
    for ((text, reading) in furiganaSegments(m.expression, m.reading)) {
        if (!m.matched.startsWith(text, pos)) break
        if (reading != null) out += RubyRun(pos, pos + text.length, reading)
        pos += text.length
    }
    return out
}

/** Places [runs] on [line]'s character boxes. A run covers the characters whose text starts inside it. */
fun rubyMarks(line: OcrLine, runs: List<RubyRun>): List<RubyMark> {
    if (runs.isEmpty()) return emptyList()
    val starts = IntArray(line.chars.size)
    var offset = 0
    line.chars.forEachIndexed { i, c -> starts[i] = offset; offset += c.text.length }
    val thickness = if (line.vertical) line.box.width else line.box.height
    return runs.mapNotNull { run ->
        val boxes = line.chars.filterIndexed { i, _ -> starts[i] >= run.start && starts[i] < run.end }.map { it.box }
        if (boxes.isEmpty()) return@mapNotNull null
        val union = Box(boxes.minOf { it.left }, boxes.minOf { it.top }, boxes.maxOf { it.right }, boxes.maxOf { it.bottom })
        RubyMark(run.reading, union, line.vertical, thickness)
    }
}

/**
 * Text size for a reading of [length] kana over a run [extent] long, all in the same unit: [FILL] of the line
 * thickness, shrunk to fit the run's extent plus half a line of overhang, but never below [floor].
 */
fun rubyTextSize(thickness: Float, extent: Float, length: Int, floor: Float): Float {
    val wanted = FILL * thickness
    val fit = if (length > 0) (extent + 0.5f * thickness) / length else wanted
    return max(floor, min(wanted, fit))
}

/**
 * Readings per line text, none for words in the known set. Lookups hit the dictionary database, so call [marksFor] off
 * the main thread; a line seen before is served from memory until the known set is replaced.
 */
class FuriganaReadings(
    private val headwordAt: (String, Int) -> HeadwordMatch?,
    private val known: () -> Set<String> = { emptySet() },
    private val capacity: Int = 512,
) {
    constructor(lookup: Lookup, known: () -> Set<String>) : this({ text, i ->
        lookup.at(text, i).firstOrNull()?.let { HeadwordMatch(it.matched, it.entry.expression, it.entry.reading) }
    }, known)

    private val cache = object : LinkedHashMap<String, List<RubyRun>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<RubyRun>>) = size > capacity
    }
    private var cachedFor: Set<String> = emptySet()

    fun runs(text: String): List<RubyRun> {
        val knownNow = known()
        synchronized(cache) {
            // The known set is replaced, never edited, so identity says whether the cached runs still fit it.
            if (knownNow !== cachedFor) {
                cache.clear()
                cachedFor = knownNow
            }
            cache[text]
        }?.let { return it }
        val computed = rubyRuns(text, { isKnownWord(knownNow, it.expression, it.reading) }) { headwordAt(text, it) }
        synchronized(cache) { if (knownNow === cachedFor) cache[text] = computed }
        return computed
    }

    fun marksFor(lines: List<OcrLine>, beforeLine: () -> Unit = {}): List<RubyMark> =
        lines.flatMap { line ->
            beforeLine()
            rubyMarks(line, runs(line.text))
        }
}

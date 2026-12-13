package app.shiori.backlog

import app.shiori.layout.Sentences

/** A sentence picked for translation: characters [start, end) of the text of the entry [entryId]. */
data class Pick(val entryId: Long, val start: Int, val end: Int)

/** [picks] with the sentence of [entry] around [index] added, or removed when it is already picked. */
fun togglePick(picks: List<Pick>, entry: BacklogEntry, index: Int): List<Pick> {
    val range = Sentences.rangeAround(entry.text, index)
    if (range.isEmpty()) return picks
    val picked = picks.firstOrNull { it.entryId == entry.id && it.start <= index && index < it.end }
    return if (picked != null) picks - picked else picks + Pick(entry.id, range.first, range.last + 1)
}

/**
 * The picked sentences in the order the game showed them (entry ids grow with time), each trimmed: sentences of one
 * entry joined directly, entries by a line break. A pick that no longer fits its entry (the line is gone, or a later
 * read shortened it) is left out.
 */
fun pickedText(picks: List<Pick>, entries: List<BacklogEntry>): String {
    val texts = entries.associate { it.id to it.text }
    return picks.filter { p -> texts[p.entryId]?.let { p.end <= it.length } == true }
        .sortedWith(compareBy({ it.entryId }, { it.start }))
        .groupBy { it.entryId }
        .map { (id, ps) -> ps.joinToString("") { texts.getValue(id).substring(it.start, it.end).trim() } }
        .joinToString("\n")
}

/**
 * The dictionary words of [text], left to right: at each position [matchLength] gives the length of the longest word
 * found there (0 for none), the scan continues after it.
 */
fun wordRanges(text: String, matchLength: (Int) -> Int): List<IntRange> {
    val words = ArrayList<IntRange>()
    var i = 0
    while (i < text.length) {
        val n = matchLength(i)
        if (n > 0) {
            words += i until minOf(text.length, i + n)
            i += n
        } else {
            i++
        }
    }
    return words
}

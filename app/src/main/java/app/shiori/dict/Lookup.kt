package app.shiori.dict

import java.text.Normalizer

/**
 * One word of one dictionary. [entry] is its first sense (headword, reading, rules, score); [senses] are all the rows
 * of the word in that dictionary, ordered by [orderSenses]: a per-sense dictionary like JMdict has one row per sense,
 * a dictionary that keeps the senses in one row has `listOf(entry)`.
 */
data class LookupResult(
    val entry: TermEntry,
    val matched: String,
    val reasons: List<String>,
    val frequencies: List<Frequency>,
    val senses: List<TermEntry> = listOf(entry),
    val pitches: List<PitchAccent> = emptyList(),
) {
    /** The deinflection steps undone to reach the headword, in Yomitan's display form ("negative « past"); null for the dictionary form. */
    val inflection: String? get() = reasons.takeIf { it.isNotEmpty() }?.joinToString(INFLECTION_SEPARATOR)
}

private const val INFLECTION_SEPARATOR = " « "

private val COMMON_TAGS = setOf("P", "priority form", "★", "common")

/** True when a dictionary marks the word as common (JMdict's priority flag, Jitendex's priority form). */
val LookupResult.isCommon: Boolean get() = senses.any { row -> row.definitionTags.any { it in COMMON_TAGS } }

/** The `forms` row of a yomitan JMdict word: its glossary lists the alternative spellings, it is not a sense. */
val TermEntry.isFormsRow: Boolean get() = "forms" in definitionTags

/** Number of the sense a row is (the leading number of its definition tags: "1 n", "2 n abbr"), null if it has none. */
val TermEntry.senseNumber: Int? get() = definitionTags.firstNotNullOfOrNull { it.toIntOrNull() }

/**
 * Rows of one word in sense order: by sense number, then score descending (each sense's score is one lower than the
 * previous), then the order given (database order); the `forms` row last.
 */
fun orderSenses(rows: List<TermEntry>): List<TermEntry> =
    rows.sortedWith(
        compareBy<TermEntry> { it.isFormsRow }
            .thenBy { it.senseNumber ?: Int.MAX_VALUE }
            .thenByDescending { it.score },
    )

/**
 * Dictionary lookup from a tapped character, like Yomitan's scan: every word that starts there, the longest match first
 * (tapping 気 in 気がする gives 気がする, then 気).
 */
class Lookup(private val db: DictionaryDb, private val deinflector: Deinflector) {

    private class Hit(val entry: TermEntry, val matched: String, val reasons: List<String>, val exact: Boolean)

    fun at(line: String, charIndex: Int, maxLength: Int = 16): List<LookupResult> {
        if (charIndex !in line.indices || !isWordChar(line, charIndex)) return emptyList()
        var end = charIndex
        while (end < line.length && end - charIndex < maxLength && isWordChar(line, end)) end++
        // Do not cut a surrogate pair in half.
        if (end < line.length && end > charIndex && Character.isLowSurrogate(line[end])) end--
        if (end <= charIndex) return emptyList()

        // (matched substring, deinflection) pairs for every prefix, longest first.
        val pairs = ArrayList<Pair<String, Deinflection>>()
        val texts = LinkedHashSet<String>()
        for (e in end downTo charIndex + 1) {
            val sub = line.substring(charIndex, e)
            for (variant in variants(sub)) {
                for (d in deinflector.deinflect(variant)) {
                    pairs += sub to d
                    texts += d.text
                }
            }
        }
        if (texts.isEmpty()) return emptyList()

        val byText = pairs.groupBy { it.second.text }
        // Rows of one word in one dictionary are one result: the word's hit is its best row's, its senses are the rows
        // that matched equally well (same length, same deinflection steps). The `forms` row is attached whatever it matched.
        class Word(var best: Hit, val forms: List<TermEntry>) { val hits = ArrayList<Hit>() }
        val words = LinkedHashMap<List<Any>, Word>()
        val terms = db.findTerms(texts)
        fun keyOf(e: TermEntry) = listOf(e.dictionary, e.expression, e.reading, e.sequence)
        val formsRows = terms.filter { it.isFormsRow }.groupBy { keyOf(it) }
        for (entry in terms) {
            if (entry.isFormsRow) continue
            var rowBest: Hit? = null
            for (text in setOf(entry.expression, entry.reading)) {
                for ((matched, d) in byText[text].orEmpty()) {
                    if (!deinflector.rulesMatch(d.rules, entry.rules)) continue
                    val hit = Hit(entry, matched, d.reasons, d.text == entry.expression)
                    if (rowBest == null || better(hit, rowBest)) rowBest = hit
                }
            }
            if (rowBest == null) continue
            val w = words.getOrPut(keyOf(entry)) { Word(rowBest, formsRows[keyOf(entry)].orEmpty()) }
            if (better(rowBest, w.best)) w.best = rowBest
            w.hits += rowBest
        }
        val best = LinkedHashMap<List<Any>, Pair<Hit, List<TermEntry>>>()
        for ((key, w) in words) {
            val top = w.best
            val rows = w.hits.filter { it.matched.length == top.matched.length && it.reasons.size == top.reasons.size }
                .map { it.entry }
            val senses = orderSenses(rows + w.forms)
            val first = senses.first()
            best[key] = Hit(first, top.matched, top.reasons, top.exact) to senses
        }

        // Order follows Yomitan's Translator._sortTermDictionaryEntries (ee81f8d, ext/js/language/translator.js) without a
        // sort-frequency dictionary; frequency rank is only the final tie-break.
        val ranked = best.values.map { (h, senses) -> Triple(h, senses, db.frequencies(h.entry.expression, h.entry.reading)) }
        return ranked
            .sortedWith(
                compareByDescending<Triple<Hit, List<TermEntry>, List<Frequency>>> { it.first.matched.length }
                    .thenBy { it.first.reasons.size }
                    .thenByDescending { it.first.exact }
                    .thenBy { it.first.entry.dictionaryIndex }
                    .thenByDescending { it.first.entry.score }
                    .thenBy { p -> p.third.minOfOrNull { it.value } ?: Int.MAX_VALUE }
                    .thenBy { it.first.entry.expression }
                    .thenBy { it.first.entry.sequence }
            )
            .map { (h, senses, freqs) ->
                LookupResult(h.entry, h.matched, h.reasons, freqs, senses, db.pitches(h.entry.expression, h.entry.reading))
            }
    }

    private fun better(a: Hit, b: Hit) = when {
        a.matched.length != b.matched.length -> a.matched.length > b.matched.length
        a.reasons.size != b.reasons.size -> a.reasons.size < b.reasons.size
        else -> a.exact && !b.exact
    }

    private fun isWordChar(s: String, i: Int): Boolean {
        val c = s[i]
        if (Character.isSurrogate(c)) {
            val cp = if (Character.isHighSurrogate(c) && i + 1 < s.length) s.codePointAt(i)
            else if (Character.isLowSurrogate(c) && i > 0) s.codePointAt(i - 1) else return false
            return cp in 0x20000..0x2FA1F
        }
        return c in 'ぁ'..'ゟ' || (c in 'ァ'..'ヿ' && c != '・') ||
            c in '一'..'鿿' || c in '㐀'..'䶿' || c in '豈'..'﫿' ||
            c == '々' || c == '〆' || c in 'ｦ'..'ﾟ'
    }
}

internal fun variants(s: String): Set<String> {
    val full = toFullWidth(s)
    return linkedSetOf(s, toHiragana(s), full, toHiragana(full))
}

/**
 * Katakana to hiragana by a fixed code-point shift (ァ..ヶ); ー and everything else stay. It must map one character to
 * one character so match offsets stay valid, unlike [app.shiori.anki.convertKatakanaToHiragana] (the Yomitan port).
 */
internal fun toHiragana(s: String) = buildString {
    for (c in s) append(if (c in 'ァ'..'ヶ') (c - 0x60) else c)
}

internal fun toFullWidth(s: String): String {
    val sb = StringBuilder()
    var i = 0
    while (i < s.length) {
        val c = s[i]
        when {
            c in '!'..'~' -> sb.append(c + 0xFEE0)
            c in 'ｦ'..'ﾝ' -> {
                val next = s.getOrNull(i + 1)
                val joined = if (next == 'ﾞ' || next == 'ﾟ') Normalizer.normalize("$c$next", Normalizer.Form.NFKC) else null
                if (joined != null && joined.length == 1) {
                    sb.append(joined)
                    i++
                } else {
                    sb.append(Normalizer.normalize(c.toString(), Normalizer.Form.NFKC))
                }
            }
            c == 'ｰ' -> sb.append('ー')
            else -> sb.append(c)
        }
        i++
    }
    return sb.toString()
}

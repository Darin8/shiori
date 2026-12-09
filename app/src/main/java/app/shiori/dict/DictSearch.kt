package app.shiori.dict

import app.shiori.overlay.glossaryDefinitionLines
import app.shiori.overlay.glossaryPlainLines
import app.shiori.overlay.glossarySenses

/** From this score a JMdict word counts as common (1999800: news1/ichi1/spec1/gai1 etc.); 999800 is "somewhat common". */
const val COMMON_BASE = 1_000_000

/**
 * One word in the result list: JMdict rows of one entry (same dictionary and sequence) are one hit, shown with the
 * best-scoring spelling/reading pair that matched. Every number is a ranking key, see [hitOrder].
 */
data class SearchHit(
    val expression: String,
    val reading: String,
    val dictionary: String,
    /** Priority of the word: the best spelling's row score plus the sense number minus one (sense 1's score), higher is more common. */
    val base: Int,
    val kind: MatchKind,
    /** Matched as a Japanese word and by a gloss (kanji is 漢字 by reading and by gloss). */
    val bothWays: Boolean = false,
    /** Best (lowest) rank in an installed frequency dictionary. */
    val freq: Int = Int.MAX_VALUE,
    /** Number of the sense whose gloss matched (English), 0 for Japanese matches. */
    val sense: Int = 0,
    /** Length of the matching gloss line, shorter is a closer match. */
    val glossLength: Int = 0,
    /** Number of gloss lines in the matching sense. */
    val glossCount: Int = 0,
    /** For prefix matches, the length of the headword or reading that was matched. */
    val prefixLength: Int = 0,
    val dictionaryIndex: Int = 0,
    val sequence: Int = 0,
    /** Combined ranking score (higher first), see [Ranking]; 0 when unset. */
    val rank: Int = 0,
    /** Other spellings of the same word (at most [Ranking.ALSO_WRITTEN] of them, rare ones left out). */
    val alsoWritten: List<String> = emptyList(),
) {
    val common: Boolean get() = base > COMMON_BASE
}

/**
 * Weights of the combined ranking score (all integers; a hit's [SearchHit.rank] is their sum, higher is better):
 *
 *     rank = max(japanese, english) + COMMON_WEIGHT * commonPoints + (BOTH_WAYS_BONUS if matched both ways)
 *
 * english = -LEVEL_PENALTY[glossLevel] - VERB_MISMATCH (a "to x" query matching a gloss that is not a verb gloss)
 *           + PRIMARY_BONUS (only for level 0 and a word that is common enough: commonPoints >= PRIMARY_MIN_COMMON)
 * japanese = PRIMARY_BONUS for an exact headword/reading, -DEINFLECTED_PENALTY for a deinflected form, -PREFIX_PENALTY for a prefix
 *
 * commonPoints (0..6): the rank in an installed frequency dictionary on a log scale (<=1k 6, <=5k 5, <=20k 4, <=50k 3,
 * else 2; a word the list lacks counts at most 2); without one the JMdict priority of the best spelling (common 4,
 * somewhat common 3, ordinary 1, rare 0). The numbers were fitted against jisho.org's top results for the queries in
 * jisho-ranking.json (random search on the English queries, then rounded): jisho puts the primary meaning first and weighs
 * commonness heavily, so a common word with a weaker match (3 points of commonness = 9) beats a rare word with a
 * better one, but a common word whose first gloss is the query gets PRIMARY_BONUS on top. The penalties for prefix and
 * deinflected matches exceed the largest commonness spread so Japanese queries are ordered by match kind first.
 */
object Ranking {
    /** Penalty per [glossLevel]: 0 primary, 1 other gloss of sense 1, 2 exact in sense 2-3, 3 exact later, 4/5 whole words in sense 1/later, 6 loose, 7 prefix. */
    val LEVEL_PENALTY = intArrayOf(0, 1, 5, 6, 7, 8, 12, 50)
    const val COMMON_WEIGHT = 3
    const val PRIMARY_BONUS = 6
    const val PRIMARY_MIN_COMMON = 3
    const val BOTH_WAYS_BONUS = 10
    const val VERB_MISMATCH = 8
    const val DEINFLECTED_PENALTY = 25
    const val PREFIX_PENALTY = 50
    const val ALSO_WRITTEN = 3
    /** Rank limits of the frequency buckets, best first. */
    val FREQ_BUCKETS = intArrayOf(1_000, 5_000, 20_000, 50_000)
}

/** 0..6, see [Ranking]. [freq] is the word's best rank in the first frequency dictionary that lists it. */
internal fun commonPoints(freq: Int?, base: Int, hasFrequencies: Boolean): Int {
    val jm = when {
        base > COMMON_BASE -> 4
        base >= 900_000 -> 3
        base >= -1_000 -> 1
        else -> 0
    }
    if (!hasFrequencies) return jm
    if (freq == null) return minOf(jm, 2)
    val b = Ranking.FREQ_BUCKETS.indexOfFirst { freq <= it }
    return if (b < 0) 2 else 6 - b
}

/** The combined score of one word, see [Ranking]. [jpKind] and [enPenalty] are null when that side did not match. */
internal fun rankScore(jpKind: MatchKind?, enPenalty: Int?, enPrimary: Boolean, bothWays: Boolean, points: Int): Int {
    val jp = when (jpKind) {
        null -> null
        MatchKind.EXACT -> Ranking.PRIMARY_BONUS
        MatchKind.DEINFLECTED -> -Ranking.DEINFLECTED_PENALTY
        else -> -Ranking.PREFIX_PENALTY
    }
    val en = enPenalty?.let { -it + if (enPrimary && points >= Ranking.PRIMARY_MIN_COMMON) Ranking.PRIMARY_BONUS else 0 }
    val match = listOfNotNull(jp, en).maxOrNull() ?: -Ranking.PREFIX_PENALTY
    return match + Ranking.COMMON_WEIGHT * points + if (bothWays) Ranking.BOTH_WAYS_BONUS else 0
}

/**
 * Order of the results: the combined [SearchHit.rank] first (see [Ranking]); hits with equal rank, and hits built without
 * one, fall back to match kind (exact before whole-word before prefix), commonness tier, matched in both directions,
 * priority, frequency rank, earlier sense, shorter gloss, fewer glosses in the sense, shorter prefix match, then shorter
 * headword and stable tie-breaks.
 */
val hitOrder: Comparator<SearchHit> = compareBy<SearchHit>(
    { -it.rank },
    { it.kind },
    { -commonTier(it.base) },
    { !it.bothWays },
    { it.freq },
    { -it.base },
    { it.sense },
    { it.glossLength },
    { it.glossCount },
    { it.prefixLength },
    { it.expression.length },
    { it.dictionaryIndex },
    { it.sequence },
    { it.expression },
)

/** 3 common, 2 somewhat common, 1 ordinary, 0 rare or irregular forms (JMdict priorities as this build encodes them). */
internal fun commonTier(base: Int): Int = when {
    base > COMMON_BASE -> 3
    base >= 900_000 -> 2
    base >= -1_000 -> 1
    else -> 0
}

/** What a result row shows besides the headword. */
data class HitSummary(val partsOfSpeech: List<String>, val glosses: String)

/** Search over the enabled dictionaries, Japanese and English, like jisho.org. Blocking: call off the main thread. */
class DictSearch(private val dict: DictionaryDb, private val deinflector: Deinflector) {

    private class Row(
        val rowId: Long, val expression: String, val reading: String, val rules: Set<String>, val score: Int,
        val sequence: Int, val dictionary: String, val defTags: String, val position: Int, val gloss: String? = null,
    ) {
        val sense: Int = defTags.substringBefore(' ').toIntOrNull() ?: 1
        val base: Int = score + sense - 1
        val key: String = if (sequence != 0) "$dictionary#$sequence" else "$dictionary#$expression#$reading"
    }

    private class Group {
        var jpKind: MatchKind? = null
        var prefixLength = Int.MAX_VALUE
        val jpRows = ArrayList<Row>()
        var enKind: MatchKind? = null
        var enRow: Row? = null
        var enLength = 0
        var enCount = 0
        /** [Ranking.LEVEL_PENALTY] of the best gloss match (plus the verb mismatch), null before any. */
        var enPenalty: Int? = null
        var enPrimary = false
        var base = Int.MIN_VALUE
        /** The matched row with the lowest rowid: JMdict's first listed spelling when it matched. */
        var anyRow: Row? = null

        fun see(r: Row) {
            if (r.base > base) base = r.base
            val a = anyRow
            if (a == null || r.rowId < a.rowId) anyRow = r
        }

        fun addJp(r: Row, kind: MatchKind, prefixLen: Int) {
            see(r)
            jpRows += r
            if (jpKind == null || kind < jpKind!!) jpKind = kind
            if (kind == MatchKind.PREFIX && prefixLen < prefixLength) prefixLength = prefixLen
        }

        fun addEn(r: Row, m: GlossMatch, count: Int, level: Int, penalty: Int) {
            see(r)
            val old = enRow
            val better = old == null || penalty < enPenalty!! ||
                (penalty == enPenalty && (r.sense < old.sense || (r.sense == old.sense && m.length < enLength)))
            if (better) {
                enKind = m.kind; enRow = r; enLength = m.length; enCount = count
                enPenalty = penalty; enPrimary = level == 0 && penalty == 0
            }
        }
    }

    private val sqlite get() = dict.db

    private fun rowOf(c: android.database.Cursor, gloss: Boolean = false) = Row(
        rowId = c.getLong(0), expression = c.getString(1), reading = c.getString(2),
        rules = c.getString(3).split(' ').filter { it.isNotEmpty() }.toSet(), score = c.getInt(4), sequence = c.getInt(5),
        dictionary = c.getString(6), defTags = c.getString(7), position = c.getInt(8), gloss = if (gloss) c.getString(9) else null,
    )

    private val cols = "t.rowid, t.expression, t.reading, t.rules, t.score, t.sequence, t.dictionary, t.def_tags, d.position"

    private fun exactRows(texts: Collection<String>): List<Row> {
        val out = ArrayList<Row>()
        for (chunk in texts.toList().chunked(400)) {
            val marks = chunk.joinToString(",") { "?" }
            sqlite.rawQuery(
                "SELECT $cols FROM terms t JOIN dicts d ON d.title = t.dictionary WHERE d.enabled = 1 AND t.def_tags <> 'forms' " +
                    "AND (t.expression IN ($marks) OR t.reading IN ($marks))",
                (chunk + chunk).toTypedArray(),
            ).use { c -> while (c.moveToNext()) out += rowOf(c) }
        }
        return out
    }

    /** Rows whose [column] starts with [prefix], most common first (index range scan, no LIKE). */
    private fun prefixRows(column: String, prefix: String, limit: Int): List<Row> {
        val out = ArrayList<Row>()
        sqlite.rawQuery(
            "SELECT $cols FROM terms t JOIN dicts d ON d.title = t.dictionary WHERE d.enabled = 1 AND t.def_tags <> 'forms' " +
                "AND t.$column >= ? AND t.$column < ? ORDER BY t.score DESC LIMIT $limit",
            arrayOf(prefix, prefix + "￿"),
        ).use { c -> while (c.moveToNext()) out += rowOf(c) }
        return out
    }

    private fun ftsRows(match: String, limit: Int): List<Row> {
        val out = ArrayList<Row>()
        sqlite.rawQuery(
            "SELECT $cols, f.gloss FROM gloss_fts f CROSS JOIN terms t CROSS JOIN dicts d " +
                "WHERE f.gloss MATCH ? AND t.rowid = f.docid AND d.title = t.dictionary AND d.enabled = 1 LIMIT $limit",
            arrayOf(match),
        ).use { c -> while (c.moveToNext()) out += rowOf(c, gloss = true) }
        return out
    }

    private fun hasFrequencies(): Boolean =
        sqlite.rawQuery("SELECT 1 FROM meta WHERE mode = 'freq' LIMIT 1", null).use { it.moveToFirst() }

    /**
     * Ranked results for [query], at most [limit]. Japanese (or mixed) text searches headwords and readings including
     * deinflected forms, then prefixes; Latin text searches the romaji reading as Japanese and, when [englishReady]
     * (the full-text index is built), the definitions, and merges both lists by the same keys.
     */
    fun search(
        query: String,
        englishReady: Boolean = true,
        limit: Int = 1000,
        /** Polled between steps; when it turns true the search stops with a CancellationException. */
        cancelled: () -> Boolean = { false },
    ): List<SearchHit> {
        fun check() { if (cancelled()) throw kotlinx.coroutines.CancellationException("search cancelled") }
        val q = query.trim()
        val kind = classifyQuery(q)
        if (kind == QueryKind.EMPTY) return emptyList()
        val groups = LinkedHashMap<String, Group>()
        fun group(r: Row) = groups.getOrPut(r.key) { Group() }

        // Japanese side.
        val jpTexts = LinkedHashSet<String>()
        if (kind == QueryKind.LATIN) {
            romajiToKana(q)?.let { jpTexts += it; jpTexts += toKatakana(it) }
        } else {
            jpTexts += variants(q)
            jpTexts += toKatakana(toHiragana(q))
        }
        if (jpTexts.isNotEmpty()) {
            val deinflections = HashMap<String, MutableList<Deinflection>>()
            for (v in jpTexts) for (d in deinflector.deinflect(v)) deinflections.getOrPut(d.text) { ArrayList() } += d
            check()
            for (row in exactRows(deinflections.keys)) {
                var best: MatchKind? = null
                for (text in setOf(row.expression, row.reading)) {
                    for (d in deinflections[text].orEmpty()) {
                        if (!deinflector.rulesMatch(d.rules, row.rules)) continue
                        val k = if (d.reasons.isEmpty()) MatchKind.EXACT else MatchKind.DEINFLECTED
                        if (best == null || k < best) best = k
                    }
                }
                if (best != null) group(row).addJp(row, best, 0)
            }
            for (v in jpTexts) for (column in listOf("expression", "reading")) {
                check()
                for (row in prefixRows(column, v, PREFIX_ROWS)) {
                    val len = setOf(row.expression, row.reading).filter { it.startsWith(v) }.minOfOrNull { it.length } ?: v.length
                    group(row).addJp(row, MatchKind.PREFIX, len)
                }
            }
        }

        // English side.
        if (kind == QueryKind.LATIN && englishReady) {
            val words = glossTokens(q, stem = false).filter { w -> w.all { it in 'a'..'z' || it in '0'..'9' } }
            val wanted = glossTokens(q)
            // "to fly" asks for the verb: glosses that are not "to ..." lines (the noun "fly") rank lower.
            val verbQuery = q.lowercase().split(Regex("\\s+")).let { it.size > 1 && it[0] == "to" }
            if (words.isNotEmpty() && !words.all { it in STOP_WORDS || it.length < 2 }) {
                val seen = HashSet<Long>()
                fun run(match: String, limit: Int) {
                    check()
                    for (row in ftsRows(match, limit)) {
                        if (!seen.add(row.rowId)) continue
                        val lines = row.gloss.orEmpty().split('\n')
                        var best: GlossMatch? = null
                        var bestLevel = 0
                        var bestPenalty = Int.MAX_VALUE
                        for ((i, line) in lines.withIndex()) {
                            val m = matchGlossLine(line, wanted)
                            val level = glossLevel(m.kind, row.sense, i)
                            val penalty = Ranking.LEVEL_PENALTY[level] +
                                if (verbQuery && !line.trimStart().lowercase().startsWith("to ")) Ranking.VERB_MISMATCH else 0
                            if (penalty < bestPenalty || (penalty == bestPenalty && best != null && m.length < best.length)) {
                                best = m; bestLevel = level; bestPenalty = penalty
                            }
                        }
                        if (best == null) continue
                        group(row).addEn(row, best, lines.size, bestLevel, bestPenalty)
                    }
                }
                run("\"" + words.joinToString(" ") + "\"", 8000)
                if (words.size > 1) run(words.joinToString(" "), 4000)
                // Prefix expansion of a short word matches half the dictionary: only for three letters or more.
                if (words.last().length >= 3 && groups.values.count { it.enKind != null } < 100) {
                    run("\"" + (words.dropLast(1) + (words.last() + "*")).joinToString(" ") + "\"", 3000)
                }
            }
        }

        // Hits: every group gets a provisional score from what the match itself knows; the leading ones are then completed
        // with the whole word (its main spelling, other spellings, best priority, frequency) and scored for real.
        val hasFreq = hasFrequencies()
        fun hitOf(g: Group, info: WordInfo?): SearchHit? {
            val jp = g.jpKind
            val en = g.enKind
            val kinds = listOfNotNull(jp, en)
            if (kinds.isEmpty()) return null
            val base = maxOf(g.base, info?.best ?: Int.MIN_VALUE)
            val shown = g.jpRows.minByOrNull { it.rowId } ?: info?.main ?: g.anyRow!!
            val enRow = if (en != null && (jp == null || en <= jp)) g.enRow else null
            val bothWays = jp == MatchKind.EXACT && en != null && en <= MatchKind.WORD
            val points = commonPoints(info?.freq, base, hasFreq)
            return SearchHit(
                expression = shown.expression, reading = shown.reading, dictionary = shown.dictionary, base = base,
                kind = kinds.min(), bothWays = bothWays, freq = info?.freq ?: Int.MAX_VALUE,
                sense = enRow?.sense ?: 0, glossLength = if (enRow != null) g.enLength else 0, glossCount = if (enRow != null) g.enCount else 0,
                prefixLength = if (g.prefixLength == Int.MAX_VALUE) 0 else g.prefixLength,
                dictionaryIndex = shown.position, sequence = shown.sequence,
                rank = rankScore(jp, g.enPenalty, g.enPrimary, bothWays, points),
                alsoWritten = info?.spellings.orEmpty().filter { it != shown.expression }.take(Ranking.ALSO_WRITTEN),
            )
        }
        val provisional = groups.values.mapNotNull { g -> hitOf(g, null)?.let { it to g } }.sortedWith(compareBy(hitOrder) { it.first })
        val hits = (provisional.take(ENRICH_HEAD).mapNotNull { (_, g) -> hitOf(g, wordInfo(g, hasFreq)).also { check() } } +
            provisional.drop(ENRICH_HEAD).map { it.first }).sortedWith(hitOrder)
        val seenWords = HashSet<Pair<String, String>>()
        return hits.filter { seenWords.add(it.expression to it.reading) }.take(limit)
    }

    /** What the whole entry adds to a hit: see [wordInfo]. */
    private class WordInfo(val main: Row, val spellings: List<String>, val best: Int, val freq: Int?)

    /**
     * The entry behind a group: its rows are consecutive in the table (one per spelling and sense), so the neighbours of
     * a matched row by rowid are found without an index. The main spelling is the first listed one (lowest rowid);
     * spellings marked irregular (score far below) are not offered as "also written". Frequency: the best rank over
     * the spellings (and kana readings) in the first frequency dictionary that lists the word, honouring readings.
     */
    private fun wordInfo(g: Group, hasFreq: Boolean): WordInfo? {
        val any = g.anyRow ?: return null
        if (any.sequence == 0) return null
        val rows = ArrayList<Row>()
        sqlite.rawQuery(
            "SELECT $cols FROM terms t JOIN dicts d ON d.title = t.dictionary WHERE t.rowid BETWEEN ? AND ? " +
                "AND t.sequence = ? AND t.dictionary = ? AND t.def_tags <> 'forms' ORDER BY t.rowid",
            arrayOf((any.rowId - NEIGHBOURS).toString(), (any.rowId + NEIGHBOURS).toString(), any.sequence.toString(), any.dictionary),
        ).use { c -> while (c.moveToNext()) rows += rowOf(c) }
        if (rows.isEmpty()) return null
        val spellings = rows.filter { it.base > IRREGULAR_BASE }.map { it.expression }.distinct()
        return WordInfo(rows.first(), spellings, rows.maxOf { it.base }, if (hasFreq) wordFrequency(rows) else null)
    }

    private fun wordFrequency(rows: List<Row>): Int? {
        val readings = rows.map { it.reading }.toSet()
        val texts = (rows.map { it.expression } + readings).distinct()
        var bestDictionary: String? = null
        var best: Int? = null
        sqlite.rawQuery(
            "SELECT m.dictionary, m.reading, m.value FROM meta m JOIN dicts d ON d.title = m.dictionary " +
                "WHERE d.enabled = 1 AND m.mode = 'freq' AND m.expression IN (${texts.joinToString(",") { "?" }}) ORDER BY d.position, m.rowid",
            texts.toTypedArray(),
        ).use { c ->
            while (c.moveToNext()) {
                val dictionary = c.getString(0)
                if (bestDictionary != null && dictionary != bestDictionary) break
                if (!c.isNull(1) && c.getString(1) !in readings) continue
                bestDictionary = dictionary
                val v = c.getInt(2)
                val old = best
                if (old == null || v < old) best = v
            }
        }
        return best
    }

    /** The word's senses per dictionary entry (dictionary, sequence), dictionary order, each in [orderSenses] order. */
    private fun senseGroups(expression: String, reading: String): List<List<TermEntry>> =
        dict.termsOf(expression, reading).groupBy { it.dictionary to it.sequence }.values
            .map { orderSenses(it) }
            .sortedBy { it.first().dictionaryIndex }

    /** Parts of speech and the first glosses of [hit], from the first enabled dictionary that has the word. */
    fun describe(hit: SearchHit): HitSummary {
        val groups = senseGroups(hit.expression, hit.reading)
        val preferred = groups.filter { it.first().dictionary == hit.dictionary && it.first().sequence == hit.sequence }
        for (rows in preferred + (groups - preferred.toSet())) {
            val senses = rows.filter { !it.isFormsRow }
            val lines = senses.flatMap { glossaryDefinitionLines(it.glossaryJson) }
                .ifEmpty { senses.flatMap { glossaryPlainLines(it.glossaryJson).take(1) } }
            if (lines.isEmpty()) continue
            val tags = senses.first().definitionTags.filter { it.toIntOrNull() == null }
                .ifEmpty { glossarySenses(senses.first().glossaryJson).partsOfSpeech }
            return HitSummary(posLabels(tags), lines.take(3).joinToString("; "))
        }
        return HitSummary(emptyList(), "")
    }

    /**
     * The entries to show in the popup for a headword and reading: every enabled dictionary's rows for this headword and
     * reading, the rows of one entry (one row per JMdict sense) kept together as the entry's senses, like [Lookup.at].
     */
    fun entryResults(expression: String, reading: String): List<LookupResult> {
        val freqs = dict.frequencies(expression, reading)
        return senseGroups(expression, reading).map { senses ->
            LookupResult(senses.firstOrNull { !it.isFormsRow } ?: senses.first(), expression, emptyList(), freqs, senses)
        }
    }

    private companion object {
        const val PREFIX_ROWS = 400
        /** Hits completed with their whole entry (main spelling, frequency); the rest keep their provisional score. */
        const val ENRICH_HEAD = 500
        /** Rows of one entry lie within this many rowids of each other (the largest JMdict entry has 90). */
        const val NEIGHBOURS = 120L
        /** Spellings at or below this priority are JMdict's irregular/rarely used ones. */
        const val IRREGULAR_BASE = -4_000_000
        /** Queries made only of these match half the dictionary; skip the English side (romaji still works). */
        val STOP_WORDS = setOf("the", "an", "of", "to", "in", "and", "or", "is", "it", "at", "on", "be", "as", "by")
    }
}

private val POS_NAMES = mapOf(
    "n" to "Noun", "v1" to "Ichidan verb", "v5" to "Godan verb", "vt" to "Transitive", "vi" to "Intransitive",
    "vs" to "Suru verb", "vk" to "Kuru verb", "adj-i" to "I-adjective", "adj-na" to "Na-adjective", "adj-no" to "No-adjective",
    "adj-f" to "Prenominal", "adv" to "Adverb", "exp" to "Expression", "pn" to "Pronoun", "prt" to "Particle", "conj" to "Conjunction",
    "int" to "Interjection", "ctr" to "Counter", "pref" to "Prefix", "suf" to "Suffix", "num" to "Numeric", "aux" to "Auxiliary",
    "cop" to "Copula", "n-suf" to "Noun suffix", "n-pref" to "Noun prefix", "n-adv" to "Adverbial noun", "n-t" to "Temporal noun",
    "uk" to "Usually kana", "col" to "Colloquial", "sl" to "Slang", "abbr" to "Abbreviation", "arch" to "Archaic",
    "vs-i" to "Suru verb", "vs-s" to "Suru verb", "adv-to" to "Adverb",
)

/** Readable labels for JMdict part-of-speech codes: "v1 vt" becomes "Ichidan verb, Transitive". Unknown codes stay as they are. */
internal fun posLabels(tags: List<String>): List<String> = tags.map { t ->
    POS_NAMES[t] ?: when {
        t.startsWith("v5") -> "Godan verb"
        t.length <= 4 && t.startsWith("v") && t.getOrNull(1)?.isDigit() == true -> "Verb"
        else -> t
    }
}.distinct()

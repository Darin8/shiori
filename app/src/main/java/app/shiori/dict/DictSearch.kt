package app.shiori.dict

import app.shiori.overlay.glossaryDefinitionLines
import app.shiori.overlay.glossaryPlainLines
import app.shiori.overlay.glossarySenses
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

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
    /** Priority of the word: the row score plus the sense number minus one (sense 1's score), higher is more common. */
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
) {
    val common: Boolean get() = base > COMMON_BASE
}

/**
 * Ranking: match kind (exact headword/reading/gloss before whole-word before prefix), commonness tier (common,
 * somewhat common, ordinary, rare), matched in both directions, priority, frequency rank, earlier sense, shorter gloss, fewer glosses in the sense, shorter prefix match,
 * then shorter headword and stable tie-breaks.
 */
val hitOrder: Comparator<SearchHit> = compareBy<SearchHit>(
    { it.kind },
    { -commonTier(it.base) },
    { !it.bothWays },
    { -it.base },
    { it.freq },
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
        var base = Int.MIN_VALUE
        var anyRow: Row? = null

        fun see(r: Row) {
            if (r.base > base) base = r.base
            val a = anyRow
            if (a == null || r.base > a.base) anyRow = r
        }

        fun addJp(r: Row, kind: MatchKind, prefixLen: Int) {
            see(r)
            jpRows += r
            if (jpKind == null || kind < jpKind!!) jpKind = kind
            if (kind == MatchKind.PREFIX && prefixLen < prefixLength) prefixLength = prefixLen
        }

        fun addEn(r: Row, m: GlossMatch, count: Int) {
            see(r)
            val old = enRow
            val better = old == null || m.kind < enKind!! ||
                (m.kind == enKind && (r.sense < old.sense || (r.sense == old.sense && m.length < enLength)))
            if (better) { enKind = m.kind; enRow = r; enLength = m.length; enCount = count }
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
            if (words.isNotEmpty() && !words.all { it in STOP_WORDS || it.length < 2 }) {
                val seen = HashSet<Long>()
                fun run(match: String, limit: Int) {
                    check()
                    for (row in ftsRows(match, limit)) {
                        if (!seen.add(row.rowId)) continue
                        val lines = row.gloss.orEmpty().split('\n')
                        val m = lines.map { matchGlossLine(it, wanted) }.minWithOrNull(compareBy({ it.kind }, { it.length })) ?: continue
                        group(row).addEn(row, m, lines.size)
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

        // Hits, sorted, then frequency (if any) for the leading ones, sorted again, merged across dictionaries.
        val hits = groups.values.mapNotNull { g ->
            val jp = g.jpKind
            val en = g.enKind
            val kinds = listOfNotNull(jp, en)
            if (kinds.isEmpty()) return@mapNotNull null
            val shown = g.jpRows.maxByOrNull { it.base } ?: g.anyRow!!
            val enRow = if (en != null && (jp == null || en <= jp)) g.enRow else null
            SearchHit(
                expression = shown.expression, reading = shown.reading, dictionary = shown.dictionary, base = g.base,
                kind = kinds.min(),
                bothWays = jp == MatchKind.EXACT && en != null && en <= MatchKind.WORD,
                sense = enRow?.sense ?: 0, glossLength = if (enRow != null) g.enLength else 0, glossCount = if (enRow != null) g.enCount else 0,
                prefixLength = if (g.prefixLength == Int.MAX_VALUE) 0 else g.prefixLength,
                dictionaryIndex = shown.position, sequence = shown.sequence,
            )
        }.sortedWith(hitOrder)
        val ranked = if (hits.isNotEmpty() && hasFrequencies()) {
            val head = hits.take(FREQ_HEAD).map { h ->
                h.copy(freq = dict.frequencies(h.expression, h.reading).minOfOrNull { it.value } ?: Int.MAX_VALUE)
            }
            (head + hits.drop(FREQ_HEAD)).sortedWith(hitOrder)
        } else hits
        val seenWords = HashSet<Pair<String, String>>()
        return ranked.filter { seenWords.add(it.expression to it.reading) }.take(limit)
    }

    /** Parts of speech and the first glosses of [hit], from the first enabled dictionary that has the word. */
    fun describe(hit: SearchHit): HitSummary {
        val rows = ArrayList<Triple<String, String, String>>()
        sqlite.rawQuery(
            "SELECT t.dictionary, t.def_tags, t.glossary FROM terms t JOIN dicts d ON d.title = t.dictionary " +
                "WHERE d.enabled = 1 AND t.expression = ? AND t.reading = ? AND t.def_tags <> 'forms' " +
                "ORDER BY d.position, t.score DESC, t.rowid",
            arrayOf(hit.expression, hit.reading),
        ).use { c -> while (c.moveToNext()) rows += Triple(c.getString(0), c.getString(1), c.getString(2)) }
        for ((_, group) in rows.groupBy { it.first }) {
            val lines = group.flatMap { (_, _, json) -> glossaryDefinitionLines(json) }
                .ifEmpty { group.flatMap { (_, _, json) -> glossaryPlainLines(json).take(1) } }
            if (lines.isEmpty()) continue
            val tags = group.first().second.split(' ').filter { it.isNotEmpty() && it.toIntOrNull() == null }
                .ifEmpty { glossarySenses(group.first().third).partsOfSpeech }
            return HitSummary(posLabels(tags), lines.take(3).joinToString("; "))
        }
        return HitSummary(emptyList(), "")
    }

    /**
     * The entries to show in the popup for a headword and reading: every enabled dictionary's rows for this headword and reading, with
     * the rows of one JMdict entry (one row per sense) joined into a single numbered entry.
     */
    fun entryResults(expression: String, reading: String): List<LookupResult> {
        val entries = dict.findTerms(listOf(expression))
            .filter { it.expression == expression && it.reading == reading && "forms" !in it.definitionTags }
        val merged = entries.groupBy { it.dictionary to it.sequence }
            .flatMap { (key, rows) -> if (key.second == 0 || rows.size == 1) rows else listOf(mergeSenses(rows)) }
            .sortedBy { it.dictionaryIndex }
        val freqs = dict.frequencies(expression, reading)
        return merged.map { LookupResult(it, expression, emptyList(), freqs) }
    }

    private companion object {
        const val PREFIX_ROWS = 400
        const val FREQ_HEAD = 150
        /** Queries made only of these match half the dictionary; skip the English side (romaji still works). */
        val STOP_WORDS = setOf("the", "an", "of", "to", "in", "and", "or", "is", "it", "at", "on", "be", "as", "by")
    }
}

/** Joins the sense rows of one entry into one row whose glossary numbers its senses (the form the popup reads). */
internal fun mergeSenses(rows: List<TermEntry>): TermEntry {
    val first = rows.first()
    val ordered = rows.sortedBy { r -> r.definitionTags.firstOrNull { it.toIntOrNull() != null }?.toInt() ?: Int.MAX_VALUE }
    val senses = ordered.mapIndexed { i, r ->
        val body: JsonElement = try {
            val item = (Json.parseToJsonElement(r.glossaryJson) as? JsonArray)?.firstOrNull()
            (item as? JsonObject)?.get("content") ?: item ?: JsonPrimitive("")
        } catch (e: Exception) {
            JsonPrimitive("")
        }
        val tags = r.definitionTags.filter { it.toIntOrNull() == null }.map { t ->
            buildJsonObject {
                put("tag", "span")
                put("data", buildJsonObject { put("code", t) })
                put("content", t)
            }
        }
        buildJsonObject {
            put("tag", "div")
            put("data", buildJsonObject { put("sense-number", (i + 1).toString()) })
            put("content", JsonArray(tags + body))
        }
    }
    val doc = buildJsonArray {
        add(buildJsonObject {
            put("type", "structured-content")
            put("content", JsonArray(senses))
        })
    }
    return first.copy(glossaryJson = doc.toString(), definitionTags = emptyList())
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

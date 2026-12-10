package app.shiori.dict

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** One kanji of a KANJIDIC-style dictionary. [stats] are the dictionary's own keys ("strokes", "grade", "jlpt", ...). */
data class KanjiInfo(
    val character: String,
    val onyomi: List<String>,
    val kunyomi: List<String>,
    val meanings: List<String>,
    val tags: List<String>,
    val stats: Map<String, String>,
) {
    val strokeCount: Int? get() = stats["strokes"]?.toIntOrNull()

    /** Kyōiku grade 1 to 6, 8 for the rest of the jōyō list, 9 and 10 for the jinmeiyō list (KANJIDIC's numbers). */
    val gradeLabel: String?
        get() = when (val g = stats["grade"]?.toIntOrNull()) {
            null -> null
            in 1..6 -> "Grade $g"
            8 -> "Jōyō, secondary school"
            9, 10 -> "Jinmeiyō"
            else -> null
        }

    /** KANJIDIC's JLPT level is the pre-2010 four-level scale. */
    val jlptLabel: String? get() = stats["jlpt"]?.toIntOrNull()?.let { "JLPT level $it" }

    /** "7 strokes · Grade 8 · JLPT level 1", whatever of it the data has. */
    val summary: String
        get() = listOfNotNull(strokeCount?.let { if (it == 1) "1 stroke" else "$it strokes" }, gradeLabel, jlptLabel).joinToString(" · ")
}

/** Stroke paths (SVG path data, in drawing order) of a 109 by 109 KanjiVG canvas, and where each stroke's number sits. */
data class KanjiStrokes(val paths: List<String>, val numbers: List<StrokeNumber>) {
    companion object {
        const val CANVAS = 109f
    }
}

data class StrokeNumber(val x: Float, val y: Float)

private const val ROW_SEPARATOR = '\n'

/** Rows are stored as one string per column: paths and numbers each joined by a newline, a number as "x y". */
internal fun encodeStrokes(strokes: KanjiStrokes): Pair<String, String> =
    strokes.paths.joinToString(ROW_SEPARATOR.toString()) to strokes.numbers.joinToString(ROW_SEPARATOR.toString()) { "${it.x} ${it.y}" }

internal fun decodeStrokes(paths: String, numbers: String): KanjiStrokes =
    KanjiStrokes(
        paths.split(ROW_SEPARATOR).filter { it.isNotEmpty() },
        numbers.split(ROW_SEPARATOR).mapNotNull { line ->
            val (x, y) = line.split(' ').takeIf { it.size == 2 } ?: return@mapNotNull null
            StrokeNumber(x.toFloatOrNull() ?: return@mapNotNull null, y.toFloatOrNull() ?: return@mapNotNull null)
        },
    )

internal fun parseKanjiInfo(character: String, onyomi: String, kunyomi: String, tags: String, meaningsJson: String, statsJson: String): KanjiInfo {
    val meanings = (parseJson(meaningsJson) as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
    val stats = (parseJson(statsJson) as? JsonObject)?.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.contentOrNull?.let { k to it } }.orEmpty().toMap()
    return KanjiInfo(character, words(onyomi), words(kunyomi), meanings, words(tags), stats)
}

private fun words(s: String) = s.split(' ').filter { it.isNotEmpty() }

private fun parseJson(s: String) = try { Json.parseToJsonElement(s) } catch (e: kotlinx.serialization.SerializationException) { null }

/** What the entry page needs from the kanji tables. [DictionaryDb] is the real one. */
interface KanjiStore {
    fun kanji(characters: List<String>): Map<String, KanjiInfo>
    fun strokes(characters: List<String>): Map<String, KanjiStrokes>
    /** True when an enabled dictionary of this `dicts.kind` is installed. */
    fun hasDictionaryOfKind(kind: String): Boolean
}

const val KIND_KANJI = "kanji"
const val KIND_STROKES = "strokes"

/** One kanji of a headword with whatever the installed dictionaries know about it. */
data class KanjiCard(val character: String, val info: KanjiInfo?, val strokes: KanjiStrokes?)

/** [hasStrokeData] and [hasKanjiData] say whether the dictionary is installed at all, so the page can offer it. */
data class KanjiSection(val cards: List<KanjiCard>, val hasStrokeData: Boolean, val hasKanjiData: Boolean)

/** The distinct kanji of [expression], in order of appearance. */
fun headwordKanji(expression: String): List<String> {
    val out = LinkedHashSet<String>()
    var i = 0
    while (i < expression.length) {
        val cp = expression.codePointAt(i)
        if (isKanji(cp)) out += String(Character.toChars(cp))
        i += Character.charCount(cp)
    }
    return out.toList()
}

private fun isKanji(cp: Int) = cp in 0x4E00..0x9FFF || cp in 0x3400..0x4DBF || cp in 0xF900..0xFAFF || cp in 0x20000..0x2FA1F

class KanjiLookup(private val store: KanjiStore) {
    fun section(expression: String): KanjiSection {
        val kanji = headwordKanji(expression)
        val info = store.kanji(kanji)
        val strokes = store.strokes(kanji)
        return KanjiSection(
            cards = kanji.map { KanjiCard(it, info[it], strokes[it]) },
            hasStrokeData = store.hasDictionaryOfKind(KIND_STROKES),
            hasKanjiData = store.hasDictionaryOfKind(KIND_KANJI),
        )
    }
}

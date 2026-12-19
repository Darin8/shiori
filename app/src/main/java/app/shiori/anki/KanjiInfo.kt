package app.shiori.anki

import java.io.InputStream
import java.util.zip.GZIPInputStream

/** The note field that gets the kanji breakdown; cards whose note type lacks it are added without one. */
const val KANJI_INFO_FIELD = "KanjiInfo"

/** Not named `.gz`: the Android build unpacks `.gz` assets and drops the extension. */
const val KANJI_FACTS_ASSET = "kanji/kanji-facts.tsv.gzip"

/** One kanji's facts as HTML: its stroke-order diagram and its rows (meanings, readings, radical and parts). */
data class KanjiFact(val strokeSvg: String, val rows: String)

/** A kanji's keyword and mnemonic from the user's own kanji deck, as HTML with only [STORY_TAGS]' emphasis and line breaks. */
data class KanjiStory(val keyword: String, val story: String)

/**
 * The facts in [KANJI_FACTS_ASSET] (built by scripts/gen-kanji-facts.py from KANJIDIC2, KRADFILE and
 * KanjiVG): one line per kanji, `kanji TAB svg TAB rows`. [open] gives the gzipped file.
 */
class KanjiFacts(private val open: () -> InputStream) {
    /** The facts for each of [kanji] that has them. Streams the whole file, so call it off the main thread. */
    fun lookup(kanji: Collection<String>): Map<String, KanjiFact> {
        if (kanji.isEmpty()) return emptyMap()
        val wanted = kanji.toHashSet()
        val found = HashMap<String, KanjiFact>()
        GZIPInputStream(open()).bufferedReader().useLines { lines ->
            for (line in lines) {
                val first = line.indexOf('\t')
                if (first < 0 || line.substring(0, first) !in wanted) continue
                val second = line.indexOf('\t', first + 1)
                if (second < 0) continue
                found[line.substring(0, first)] = KanjiFact(line.substring(first + 1, second), line.substring(second + 1))
                if (found.size == wanted.size) break
            }
        }
        return found
    }
}

/** The distinct kanji in [word], in order; HTML tags and `漢字[かんじ]` readings are skipped (see [cleanNoteWord]). */
fun kanjiIn(word: String): List<String> {
    val seen = LinkedHashSet<String>()
    val text = cleanNoteWord(word)
    var i = 0
    while (i < text.length) {
        val cp = text.codePointAt(i)
        if (isKanji(cp)) seen += String(Character.toChars(cp))
        i += Character.charCount(cp)
    }
    return seen.toList()
}

private fun isKanji(cp: Int) =
    cp in 0x4E00..0x9FFF || cp in 0x3400..0x4DBF || cp in 0xF900..0xFAFF || cp in 0x20000..0x2FFFF

/** The Anki search for the kanji-deck notes of [kanji]: notes whose `kanji` field is exactly one of them. */
fun kanjiStorySearch(kanji: List<String>): String = kanji.joinToString(" OR ", "(", ")") { "kanji:$it" }

/** Heisig stories with less text than this are mostly a bare list of parts ("Nose . . . heart."). */
private const val SHORT_STORY_LENGTH = 60

/**
 * Keywords and stories from Heisig-style kanji notes (fields `kanji`, `keyword` and the story fields, as in the
 * NihongoShark RTK deck): the user's own story first, then Heisig's, then the Koohii ones. A short Heisig story is
 * followed by the Koohii one. Notes with neither keyword nor story are skipped; of several notes for one kanji, one
 * with the user's own story wins, then one with any story.
 */
fun kanjiStories(notes: List<AnkiNote>): Map<String, KanjiStory> {
    val best = HashMap<String, Pair<Int, KanjiStory>>()
    for (note in notes) {
        fun field(name: String) = note.fieldNames.indexOf(name).let { if (it < 0) "" else note.values.getOrNull(it).orEmpty() }
        val kanji = field("kanji").trim()
        if (kanji.isEmpty()) continue
        val keyword = field("keyword").replace(HTML_TAG, "").trim()
        val own = cleanStory(field("myStory"))
        val heisig = cleanStory(field("heisigStory"))
        val koohii = cleanStory(field("koohiiStory1")).ifEmpty { cleanStory(field("koohiiStory2")) }
        val story = when {
            own.isNotEmpty() -> own
            heisig.isEmpty() -> koohii
            koohii.isNotEmpty() && heisig.replace(HTML_TAG, "").length < SHORT_STORY_LENGTH -> "$heisig<br>$koohii"
            else -> heisig
        }
        val rank = when {
            own.isNotEmpty() -> 3
            story.isNotEmpty() -> 2
            keyword.isNotEmpty() -> 1
            else -> continue
        }
        if (rank > (best[kanji]?.first ?: 0)) best[kanji] = rank to KanjiStory(keyword, story)
    }
    return best.mapValues { it.value.second }
}

private const val SPACE = "[ \\t\\r\\n\\u00a0]"
private val BLOCK_TAGS = Regex("$SPACE*(?:</?(?:div|p|li|ul|ol)\\b[^>]*>$SPACE*)+", RegexOption.IGNORE_CASE)
private val STORY_TAGS = Regex("<(?!/?(?:b|i|u|em|strong|br)\\b)[^>]*>", RegexOption.IGNORE_CASE)
private val STORY_EDGES = Regex("\\A(?:<br[^>]*>|&nbsp;|$SPACE)+|(?:<br[^>]*>|&nbsp;|$SPACE)+\\z", RegexOption.IGNORE_CASE)
private val STORY_BLANKS = Regex("<[^>]*>|&nbsp;|$SPACE")

/** A story field with its emphasis and line breaks only; Anki's `<div>` lines become `<br>`. "" when it has no text. */
private fun cleanStory(raw: String): String {
    if (raw.replace(STORY_BLANKS, "").isEmpty()) return ""
    return raw.replace(BLOCK_TAGS, "<br>").replace(STORY_TAGS, "").replace(STORY_EDGES, "")
}

/**
 * The KanjiInfo field: one block per kanji of [kanji] that has [facts], with its story when [stories] has one.
 * The card templates show it in a collapsible "Kanji" section and style the `ki-` classes.
 */
fun kanjiInfoHtml(kanji: List<String>, facts: Map<String, KanjiFact>, stories: Map<String, KanjiStory>): String =
    kanji.joinToString("") { k ->
        val fact = facts[k] ?: return@joinToString ""
        val story = stories[k]
        buildString {
            append("<div class=\"ki\"><div class=\"ki-head\"><div class=\"ki-char\" lang=\"ja\">").append(k).append("</div>")
            if (!story?.keyword.isNullOrEmpty()) append("<div class=\"ki-kw\">").append(story!!.keyword).append("</div>")
            append(fact.strokeSvg).append("</div><div class=\"ki-body\">").append(fact.rows)
            if (!story?.story.isNullOrEmpty()) {
                append("<div class=\"ki-row ki-story\"><span class=\"ki-label\">Story</span>")
                    .append(story!!.story).append("</div>")
            }
            append("</div></div>")
        }
    }

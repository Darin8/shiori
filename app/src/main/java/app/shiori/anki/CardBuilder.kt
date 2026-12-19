package app.shiori.anki

import app.shiori.dict.Frequency
import app.shiori.dict.LookupResult
import app.shiori.dict.PitchAccent
import app.shiori.dict.distinctPositions
import app.shiori.dict.TermEntry
import java.io.File

data class CardInput(
    val result: LookupResult,
    /** The whole OCR line containing the tapped word. */
    val line: String,
    /** Index in [line] where the matched text starts. */
    val matchStart: Int,
    val pictureFileName: String,
    /** The `[sound:…]` tag of the word's clip once AnkiDroid has stored it; empty when the card has no audio. */
    val audioTag: String = "",
    /** The game's voice line, an audio file the exporter hands to AnkiDroid; null when the card has none. */
    val sentenceAudio: File? = null,
    /** The `[sound:…]` tag of [sentenceAudio] once AnkiDroid has stored it. */
    val sentenceAudioTag: String = "",
    /** The [KANJI_INFO_FIELD] value, see [kanjiInfoHtml]; empty when the note type has no such field. */
    val kanjiInfo: String = "",
)

/**
 * Field values for "JP Mining Note" cards, matching what Yomitan renders for the field mapping, with jp-mining-note's
 * handlebars ported at its default options (v1.0.10). Mapping: Key/Word {expression}, WordReading {furigana-plain},
 * PrimaryDefinition {jpmn-primary-definition}, Sentence {cloze-prefix}<b>{cloze-body}</b>{cloze-suffix},
 * WordReadingHiragana {jpmn-word-reading-hiragana}, FrequenciesStylized {jpmn-frequencies}, FrequencySort
 * {jpmn-frequency-sort}, PASilence a literal, WordAudio {audio}, SentenceAudio the game's voice line (no Yomitan equivalent), PAPositions {pitch-accent-positions}, (jp-mining-note has no field for
 * {pitch-accent-categories}). KanjiInfo is [CardInput.kanjiInfo] (no Yomitan equivalent). Names missing from the note type are ignored; every name in [fieldNames] is present in the result.
 *
 * Sentence HTML-escapes the cloze parts (Yomitan inserts raw text) because OCR text can contain a stray '<'.
 */
fun buildFields(input: CardInput, fieldNames: List<String>): Map<String, String> {
    val entry = input.result.entry
    val matched = input.result.matched
    val start = input.matchStart.coerceIn(0, input.line.length)
    val end = (start + matched.length).coerceAtMost(input.line.length)
    // A word added from the dictionary has no sentence and no picture: both fields stay empty.
    val sentence = if (input.line.isEmpty()) "" else escapeHtml(input.line.substring(0, start)) + "<b>" + escapeHtml(input.line.substring(start, end)) +
        "</b>" + escapeHtml(input.line.substring(end))
    val expression = escapeHandlebars(entry.expression)

    val values = mapOf(
        "Key" to expression,
        "Word" to expression,
        "WordReading" to escapeHandlebars(furiganaPlain(entry.expression, entry.reading)),
        "PrimaryDefinition" to JpmnTemplates.definitionList(input.result.senses, JpmnTemplates.primaryTypes(entry.dictionary)),
        "Sentence" to sentence,
        "Picture" to if (input.pictureFileName.isEmpty()) "" else "<img src=\"${input.pictureFileName}\">",
        "PASilence" to "[sound:_silence.wav]",
        "WordAudio" to input.audioTag,
        "SentenceAudio" to input.sentenceAudioTag,
        "PAPositions" to JpmnTemplates.pitchPositions(input.result.pitches),
        "WordReadingHiragana" to JpmnTemplates.wordReadingHiragana(entry),
        "FrequenciesStylized" to JpmnTemplates.frequencies(input.result.frequencies),
        "FrequencySort" to JpmnTemplates.frequencySort(entry.dictionary, input.result.frequencies),
        // A card has one entry, so the secondary and extra definitions stay empty.
        "SecondaryDefinition" to "",
        "ExtraDefinitions" to "",
        "UtilityDictionaries" to JpmnTemplates.definitionList(input.result.senses, setOf(DictType.Utility)),
        KANJI_INFO_FIELD to input.kanjiInfo,
    )
    return fieldNames.associateWith { values[it] ?: "" }
}

private fun escapeHtml(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

internal enum class DictType { Ignored, Utility, Bilingual, Monolingual }

/** jp-mining-note's handlebars (yomichan_templates/top.txt + bottom.txt, v1.0.10) for one dictionary entry. */
internal object JpmnTemplates {
    private val IGNORED = Regex("^(ADD_IGNORED_DICTIONARIES_HERE)$")
    private val UTILITY = Regex("^(NHK日本語発音アクセント新辞典|シン・漢字遣い参考|[Jj][Mm][Dd]ict( Surface)? Forms|JMedict)$")
    private val BILINGUAL = Regex(
        "^(([Jj][Mm][Dd]ict)(.*)|新和英|日本語文法辞典\\(全集\\)|KireiCake|NEW斎藤和英大辞典|CEDICT|CC-CEDICT|CantoDict|" +
            "Canto CEDICT|Words\\.hk C-E FS|CE Wiktionary|CC-Canto|ADD_BILINGUAL_DICTIONARIES_HERE)$"
    )
    private val FIRST_LINE_DICTS = Regex(
        "^(JMdict.*|Nico/Pixiv|故事・ことわざ・慣用句オンライン|四字熟語辞典オンライン|国語辞典オンライン|大辞林　第四版|新明解国語辞典　第八版)$"
    )
    private val FIRST_LINE = Regex("^(<span lang=\"ja\">)?(.*?)<br>")

    // Options (top.txt defaults).
    private val IGNORED_FREQ_DICT = Regex("^(JLPT_Level)$")
    private val IGNORED_FREQ_VALUE = Regex("❌")
    private val GRAMMAR_DICTS = Regex(
        "^(日本語文法辞典\\(全集\\)|毎日のんびり日本語教師|JLPT文法解説まとめ|どんなときどう使う 日本語表現文型辞典|絵でわかる日本語)$"
    )
    private const val NO_FREQ_DEFAULT = 9999999
    private const val GRAMMAR_OVERRIDE_VALUE = 0

    fun dictType(name: String): DictType = when {
        IGNORED.containsMatchIn(name) -> DictType.Ignored
        UTILITY.containsMatchIn(name) -> DictType.Utility
        BILINGUAL.containsMatchIn(name) -> DictType.Bilingual
        else -> DictType.Monolingual
    }

    // A card has a single dictionary entry, so it is primary unless ignored or a utility dictionary.
    private fun isPrimary(dictionary: String) = dictType(dictionary).let { it == DictType.Bilingual || it == DictType.Monolingual }

    fun primaryTypes(dictionary: String): Set<DictType> = if (isPrimary(dictionary)) setOf(dictType(dictionary)) else emptySet()

    /**
     * `<ol><li data-details="D">…</li></ol>`, or "" when the dictionary is not one of [types]; one `<li>` per row in [rows].
     *
     * Follows jp-mining-note yomichan_templates/bottom.txt (`_jpmn-get-primary-definition-value`, `jpmn-utility-dictionaries`,
     * `_jpmn-glossary-single2`) and Yomitan dec411c "group" mode: repeated definition tags are kept on every `<li>`.
     */
    fun definitionList(rows: List<TermEntry>, types: Set<DictType>): String {
        val first = rows.firstOrNull() ?: return ""
        if (dictType(first.dictionary) !in types) return ""
        return rows.joinToString("", "<ol>", "</ol>") { row ->
            "<li data-details=\"${escapeHandlebars(row.dictionary)}\">${glossarySingle(row)}</li>"
        }
    }

    private fun glossarySingle(entry: TermEntry): String {
        val sb = StringBuilder()
        sb.append("<span class=\"dict-group__tag-list\">")
        for (tag in entry.definitionTags) {
            sb.append("<span class=\"dict-group__tag dict-group__tag--name\"><span class=\"dict-group__tag-inner\">")
                .append(escapeHandlebars(tag)).append("</span></span>")
        }
        sb.append("<span class=\"dict-group__tag dict-group__tag--dict\"><span class=\"dict-group__tag-inner\">")
            .append(escapeHandlebars(entry.dictionary)).append("</span></span></span>")
        var glossary = formatGlossary(entry.glossaryJson)
        // opt-wrap-first-line-spans: dictionaries not in the first-line exceptions get their first line wrapped.
        if (!FIRST_LINE_DICTS.containsMatchIn(entry.dictionary)) {
            FIRST_LINE.find(glossary)?.let { m ->
                glossary = m.groupValues[1] + "<span class=\"dict-group__glossary--first-line\">" + m.groupValues[2] +
                    "</span><span class=\"dict-group__glossary--first-line-break\"><br></span>" + glossary.substring(m.range.last + 1)
            }
        }
        sb.append("<span class=\"dict-group__glossary\">").append(glossary).append("</span>")
        return sb.toString()
    }

    fun wordReadingHiragana(entry: TermEntry): String {
        val reading = entry.reading.ifEmpty { entry.expression }
        return convertKatakanaToHiragana(reading, keepProlongedSoundMarks = false)
    }

    /** Yomitan's `pitch-accent-positions`: "[2]", or an `<ol>` of them when a word has several patterns. */
    fun pitchPositions(pitches: List<PitchAccent>): String {
        val positions = distinctPositions(pitches)
        return when (positions.size) {
            0 -> ""
            1 -> "[${positions[0]}]"
            else -> positions.joinToString("", "<ol>", "</ol>") { "<li>[$it]</li>" }
        }
    }

    fun frequencies(frequencies: List<Frequency>): String = frequencies.joinToString("") { f ->
        "<div class=\"frequencies__group\" data-details=\"${escapeHandlebars(f.dictionary)}\">" +
            "<div class=\"frequencies__number\"><span class=\"frequencies__number-inner\">" +
            escapeHandlebars(f.display).replace("❌", "✖") +
            "</span></div><div class=\"frequencies__dictionary\"><span class=\"frequencies__dictionary-inner\">" +
            escapeHandlebars(f.dictionary) + "</span></div></div>"
    }

    /** jpmn-frequency-sort with opt-freq-sorting-method "harmonic" (the default), as JS arithmetic. */
    fun frequencySort(dictionary: String, frequencies: List<Frequency>): String {
        var result = -1.0
        var previousDict = ""
        var t = 1.0
        for (f in frequencies) {
            if (IGNORED_FREQ_DICT.containsMatchIn(f.dictionary) || IGNORED_FREQ_VALUE.containsMatchIn(f.display)) continue
            // Only the first frequency of each dictionary counts.
            if (previousDict == f.dictionary) continue
            previousDict = f.dictionary
            val n = Regex("\\d+").find(f.display)?.value?.toDouble() ?: 0.0
            if (n > 0) {
                if (result == -1.0) {
                    result = 1 / n
                } else {
                    result += 1 / n
                    t += 1
                }
            }
        }
        val value: Int = when {
            result == -1.0 -> NO_FREQ_DEFAULT
            else -> toInt32((1 / result) * t)
        }
        return if (GRAMMAR_DICTS.containsMatchIn(dictionary)) GRAMMAR_OVERRIDE_VALUE.toString() else value.toString()
    }

    /** JavaScript's `x >> 0`. */
    private fun toInt32(x: Double): Int = if (x.isNaN() || x.isInfinite()) 0 else x.toLong().toInt()
}

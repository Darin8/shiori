package app.shiori.translate.mnn

import app.shiori.translate.TranslationException
import app.shiori.translate.TranslationPrompt

/**
 * Cleans Gemma's output and rejects the two failures PlayTranslate counted on a 500-sentence corpus (0.4% in all):
 * the model echoing the Japanese back, and the model listing several options instead of one translation. PlayTranslate
 * only measured them; here they throw a [TranslationException] so the next engine in the list translates the line.
 */
internal object GemmaOutput {
    private val kana = Regex("[\\u3040-\\u309f\\u30a0-\\u30ff]")
    private val letter = Regex("\\p{L}")
    private val listItem = Regex("^\\s*([*\\-•]|\\d+[.)])\\s+\\S")
    private val optionLabel = Regex("\\boption\\s*[1-9a-c]\\b", RegexOption.IGNORE_CASE)

    /** The translation of [source] from [raw], or a [TranslationException] when [raw] is not one. */
    fun check(raw: String, source: String): String {
        val out = TranslationPrompt.clean(raw, source)
        if (out.isBlank()) throw TranslationException("Gemma 4 E2B returned nothing")
        if (isEcho(out, source)) throw TranslationException("Gemma 4 E2B repeated the Japanese instead of translating")
        if (isOptionsDump(out, source)) throw TranslationException("Gemma 4 E2B listed several options")
        return out
    }

    /** The source itself, or mostly kana (none of the targets Shiori offers has any). */
    internal fun isEcho(out: String, source: String): Boolean {
        if (out == source.trim()) return true
        val letters = letter.findAll(out).count()
        return letters > 0 && kana.findAll(out).count() * 10 >= letters * 3
    }

    /** Two or more bullet or numbered lines, or an "Option 1" label, for a source that is not itself a list. */
    internal fun isOptionsDump(out: String, source: String): Boolean {
        if (source.lines().count { listItem.containsMatchIn(it) } >= 2) return false
        return out.lines().count { listItem.containsMatchIn(it) } >= 2 || optionLabel.containsMatchIn(out)
    }
}

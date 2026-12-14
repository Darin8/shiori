package app.shiori.grammar

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/** One grammar point of a sentence, as a grammar guide would list it. */
data class GrammarPoint(
    /** The characters of the sentence this point covers, as the model copied them; may not match the sentence exactly. */
    val text: String,
    /** The pattern's dictionary form, e.g. 〜てもらう. */
    val pattern: String,
    /** What it adds here, in a few words. */
    val meaning: String,
    /** How it works in this sentence, in plain words. */
    val explanation: String,
    /** The JLPT level the model gave it (N5 to N1), or null. */
    val level: String?,
)

/** A sentence's translation and its grammar points in the order they appear. */
data class GrammarBreakdown(val translation: String, val points: List<GrammarPoint>)

/** The model's answer couldn't be read as a breakdown. */
class GrammarFormatException(message: String) : Exception(message)

private val json = Json { isLenient = true; ignoreUnknownKeys = true }
private val thinkBlock = Regex("<think>.*?(</think>|$)", RegexOption.DOT_MATCHES_ALL)
private val jlpt = Regex("N[1-5]")

/**
 * Reads a breakdown from a model's reply: reasoning blocks and Markdown fences around the JSON are ignored, points
 * without a pattern or an explanation are dropped. Throws [GrammarFormatException] when no breakdown is there.
 */
fun parseBreakdown(reply: String): GrammarBreakdown {
    val text = thinkBlock.replace(reply, "")
    val start = text.indexOf('{')
    val end = text.lastIndexOf('}')
    if (start < 0 || end <= start) throw GrammarFormatException("no JSON object in the reply")
    val root = try {
        json.parseToJsonElement(text.substring(start, end + 1)).jsonObject
    } catch (e: SerializationException) {
        throw GrammarFormatException("the reply's JSON is malformed: ${e.message}")
    } catch (e: IllegalArgumentException) {
        throw GrammarFormatException("the reply is not a JSON object")
    }
    val points = (root["points"] as? JsonArray).orEmpty().mapNotNull { element ->
        val o = element as? JsonObject ?: return@mapNotNull null
        val pattern = o.string("pattern")
        val explanation = o.string("explanation")
        if (pattern.isEmpty() || explanation.isEmpty()) return@mapNotNull null
        GrammarPoint(
            text = o.string("text"),
            pattern = pattern,
            meaning = o.string("meaning"),
            explanation = explanation,
            level = jlpt.find(o.string("level").uppercase())?.value,
        )
    }
    val translation = root.string("translation")
    if (translation.isEmpty() && points.isEmpty()) throw GrammarFormatException("the reply has neither a translation nor points")
    return GrammarBreakdown(translation, points)
}

private fun JsonObject.string(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()

/** The breakdown as the JSON [parseBreakdown] reads, for the cache. */
fun GrammarBreakdown.toJson(): String = buildJsonObject {
    put("translation", translation)
    putJsonArray("points") {
        points.forEach { p ->
            addJsonObject {
                put("text", p.text)
                put("pattern", p.pattern)
                put("meaning", p.meaning)
                put("explanation", p.explanation)
                p.level?.let { put("level", it) }
            }
        }
    }
}.toString()

/**
 * Where each point's [GrammarPoint.text] sits in the sentence, or null when it isn't there. Points come in sentence
 * order, so each is looked for after the previous match first, then anywhere; spaces the model added are ignored.
 */
fun locatePoints(sentence: String, points: List<GrammarPoint>): List<IntRange?> {
    var cursor = 0
    return points.map { p ->
        val needle = p.text.filterNot { it.isWhitespace() }
        if (needle.isEmpty()) return@map null
        val at = sentence.indexOf(needle, cursor).takeIf { it >= 0 } ?: sentence.indexOf(needle).takeIf { it >= 0 }
        at?.let { start ->
            cursor = start + needle.length
            start until start + needle.length
        }
    }
}

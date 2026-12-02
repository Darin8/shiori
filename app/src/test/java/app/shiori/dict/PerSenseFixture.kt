package app.shiori.dict

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * A small dictionary shaped like the yomitan build of JMdict: one term-bank row per sense (rows of a word share
 * expression, reading and sequence, `def_tags` starts with the sense number and the part of speech, each score one
 * lower than the previous sense) plus a `forms` row listing the alternative spellings. The rows are real ones from
 * "JMdict [2026-11-11]" (猫 seq 1467640, 食べる seq 1358280), the structured content verbatim apart from the
 * wheelbarrow row's second `see:` item. Rows are listed out of order on purpose.
 */
object PerSenseFixture {
    const val JMDICT = "JMdict [2026-11-11]"

    private fun ul(vararg lines: String): String {
        val li = lines.joinToString(",") { """{"content":"$it","tag":"li"}""" }
        return """{"content":[$li],"data":{"content":"glossary"},"lang":"en","style":{"listStyleType":"circle"},"tag":"ul"}"""
    }

    private fun glossary(vararg lines: String) = """{"content":${ul(*lines)},"type":"structured-content"}"""

    /** Sense row with a cross-reference list after the glosses, as JMdict has for 猫 sense 4. */
    private fun withSee(gloss: String, target: String, targetGloss: String): String {
        val see = """{"content":{"content":["see: ",{"content":"$target","href":"?query=$target&wildcards=off","lang":"ja","tag":"a"},""" +
            """{"content":" $targetGloss","data":{"content":"refGlosses"},"style":{"fontSize":"65%","verticalAlign":"middle"},"tag":"span"}],"tag":"li"},""" +
            """"data":{"content":"references"},"lang":"en","style":{"listStyleType":"none"},"tag":"ul"}"""
        return """{"content":[${ul(gloss)},$see],"type":"structured-content"}"""
    }

    fun term(expr: String, reading: String, tags: String, rules: String, score: Int, glossary: String, seq: Int) =
        """["$expr","$reading","$tags","$rules",$score,[$glossary],$seq,""]"""

    val rows: List<String> = listOf(
        term("猫", "ねこ", "3 n", "", 1999798, glossary("geisha"), 1467640),
        term("猫", "ねこ", "forms", "", 1999796, """"猫（★）","ネコ"""", 1467640),
        term("猫", "ねこ", "1 n", "", 1999800, glossary("cat (esp. the domestic cat, Felis catus)", "feline"), 1467640),
        term("猫", "ねこ", "4 n abbr", "", 1999797, withSee("wheelbarrow", "猫車", "wheelbarrow"), 1467640),
        term("猫", "ねこ", "2 n", "", 1999799, glossary("shamisen"), 1467640),
        term("食べる", "たべる", "2 v1 vt", "v1", 1999799, glossary("to live on (e.g. a salary)", "to live off", "to subsist on"), 1358280),
        term("食べる", "たべる", "1 v1 vt", "v1", 1999800, glossary("to eat"), 1358280),
        // Made up: sense 1 is a verb, sense 2 a plain noun, so a conjugated form can only be sense 1.
        term("走る", "はしる", "2 n", "", 1999799, glossary("running (made-up noun sense)"), 7),
        term("走る", "はしる", "1 v5 vi", "v5", 1999800, glossary("to run"), 7),
    )

    fun zip(title: String, terms: List<String>, tagBank: String? = null): ByteArrayInputStream {
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { z ->
            fun put(name: String, text: String) { z.putNextEntry(ZipEntry(name)); z.write(text.toByteArray()); z.closeEntry() }
            put("index.json", """{"title":"$title","format":3,"revision":"t"}""")
            if (tagBank != null) put("tag_bank_1.json", tagBank)
            put("term_bank_1.json", terms.joinToString(prefix = "[", postfix = "]"))
        }
        return ByteArrayInputStream(bytes.toByteArray())
    }

    fun import(db: DictionaryDb, title: String = JMDICT, terms: List<String> = rows) = importYomitanZip(zip(title, terms), db)
}

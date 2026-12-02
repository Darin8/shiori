package app.shiori.dict

import androidx.test.core.app.ApplicationProvider
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Search quality against the real JMdict (528k rows, imported before the full-text index existed, so this also runs the
 * upgrade and the background build). Skipped when the file is missing; the original is copied, never modified.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RealJmdictSearchTest {
    private val log = File(System.getenv("SHIORI_SEARCH_LOG") ?: "build/search-quality.txt").also { it.parentFile?.mkdirs(); it.writeText("") }
    private fun say(s: String) { println(s); log.appendText(s + "\n", Charsets.UTF_8) }

    private val source = File(
        System.getenv("SHIORI_REAL_DB")
            ?: "C:/Users/dangu/AppData/Local/Temp/claude/6bf90d37a13c4897/efa45ad9-7983-4505-99c4-697a15a55f2d/scratchpad/dict.db",
    )

    @Test fun searchQuality() {
        assumeTrue("real dictionary database not found", source.exists())
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val target = context.getDatabasePath("real-search.db").also { it.parentFile!!.mkdirs() }
        source.copyTo(target, overwrite = true)
        val sizeBefore = target.length()
        val db = DictionaryDb(context, "real-search.db")
        val deinflector = Deinflector(File("src/main/assets/japanese-transforms.json").readText())
        val search = DictSearch(db, deinflector)
        try {
            val indexer = GlossIndexer(db)
            val t0 = System.nanoTime()
            indexer.runBlocking()
            val buildMs = (System.nanoTime() - t0) / 1_000_000
            val sizeAfter = target.length()
            say("REAL-SEARCH index build ${buildMs} ms; db ${sizeBefore / 1_000_000} MB -> ${sizeAfter / 1_000_000} MB")
            val indexed = db.db.rawQuery("SELECT COUNT(*) FROM gloss_fts", null).use { it.moveToFirst(); it.getLong(0) }
            say("REAL-SEARCH indexed rows: $indexed")

            fun show(q: String): List<SearchHit> {
                val t = System.nanoTime()
                val hits = search.search(q)
                val ms = (System.nanoTime() - t) / 1_000_000
                val top = hits.take(5).joinToString(" | ") { "${it.expression}【${it.reading}】${it.kind.name[0]}${if (it.bothWays) "+" else ""} ${it.base}" }
                say("REAL-SEARCH '$q' (${hits.size} hits, $ms ms): $top")
                return hits
            }

            val expectedFirst = listOf(
                "cat" to "猫", "dog" to "犬", "water" to "水", "name" to "名前", "neko" to "猫", "taberu" to "食べる",
                "kanji" to "漢字", "食べた" to "食べる", "たべる" to "食べる",
            )
            val failures = ArrayList<String>()
            for ((q, word) in expectedFirst) { val got = show(q).first().expression; if (got != word) failures += "top-1 for $q: expected $word but was $got" }
            if (show("eat").take(3).none { it.expression == "食べる" }) failures += "eat: 食べる not in the top 3"
            val hashi = show("hashi").take(5).map { it.expression }
            if (!("橋" in hashi && "箸" in hashi)) failures += "hashi: 橋 and 箸 not both in the top 5: $hashi"

            for (q in listOf("to eat", "eating", "tokyo", "toukyou", "tōkyō", "ohayou", "ra-men", "sakana", "fish", "raw fish", "beautiful", "school", "gakkou", "ikimasu", "tabenai", "犬", "ねこ", "走った", "かんじ", "kon", "the", "a")) show(q)
            val d = search.describe(show("cat").first())
            say("REAL-SEARCH describe(猫): ${d.partsOfSpeech} ${d.glosses}")
            val entries = show("cat").first().let { search.entryResults(it.expression, it.reading) }
            say("REAL-SEARCH entryResults(猫): ${entries.size} entries")

            // One row per sense: the lookup carries every sense of the word, in order, with the forms row last.
            val lookup = Lookup(db, deinflector)
            val cat = lookup.at("猫", 0).first { it.entry.dictionary.startsWith("JMdict") }
            say("REAL-SEARCH at(猫): ${cat.entry.expression}/${cat.entry.reading} ${cat.senses.size} senses: ${cat.senses.map { it.definitionTags.joinToString(" ") }}")
            if (cat.entry.expression != "猫" || cat.entry.reading != "ねこ") failures += "at(猫): ${cat.entry.expression}/${cat.entry.reading}"
            val catSenses = cat.senses.filter { !it.isFormsRow }.map { app.shiori.overlay.glossaryPlainLines(it.glossaryJson).first() }
            if (catSenses.size < 4) failures += "at(猫): only ${catSenses.size} senses"
            else if (!(catSenses[0].startsWith("cat") && catSenses[1] == "shamisen" && catSenses[2] == "geisha" && catSenses[3] == "wheelbarrow"))
                failures += "at(猫): senses out of order: $catSenses"
            if (!cat.senses.last().isFormsRow) failures += "at(猫): forms row is not last"
            val taberu = lookup.at("食べる", 0).first { it.entry.dictionary.startsWith("JMdict") }.senses.filter { !it.isFormsRow }
                .map { app.shiori.overlay.glossaryPlainLines(it.glossaryJson).first() }
            say("REAL-SEARCH at(食べる): $taberu")
            if (taberu.size < 2 || taberu[0] != "to eat" || !taberu[1].startsWith("to live on")) failures += "at(食べる): $taberu"
            val inflected = lookup.at("食べた", 0).first { it.entry.dictionary.startsWith("JMdict") }
            if (inflected.matched != "食べた" || inflected.senses.size < 2) failures += "at(食べた): ${inflected.matched} ${inflected.senses.size}"
            assertTrue(failures.joinToString("; "), failures.isEmpty())
        } finally {
            db.close()
        }
    }
}

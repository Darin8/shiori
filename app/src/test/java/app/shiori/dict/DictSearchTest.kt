package app.shiori.dict

import androidx.test.core.app.ApplicationProvider
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Search on a small JMdict-shaped fixture: ranking, both directions, deinflection, the importer's index and the backfill. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DictSearchTest {
    private lateinit var db: DictionaryDb
    private lateinit var search: DictSearch
    private val deinflector = Deinflector(File("src/main/assets/japanese-transforms.json").readText())

    private fun gloss(vararg lines: String): String {
        val li = lines.joinToString(",") { """{"tag":"li","content":"$it"}""" }
        return """[{"type":"structured-content","content":{"tag":"ul","data":{"content":"glossary"},"content":[$li]}}]"""
    }

    private fun term(expr: String, reading: String, tags: String, rules: String, score: Int, glossary: String, seq: Int) =
        """["$expr","$reading","$tags","$rules",$score,$glossary,$seq,""]"""

    private fun zip(title: String, terms: List<String>): ByteArrayInputStream {
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { z ->
            fun put(name: String, text: String) { z.putNextEntry(ZipEntry(name)); z.write(text.toByteArray()); z.closeEntry() }
            put("index.json", """{"title":"$title","format":3,"revision":"t"}""")
            put("term_bank_1.json", terms.joinToString(prefix = "[", postfix = "]"))
        }
        return ByteArrayInputStream(bytes.toByteArray())
    }

    private val fixture = listOf(
        term("猫", "ねこ", "1 n", "", 1999800, gloss("cat (esp. the domestic cat, Felis catus)", "feline"), 1),
        term("猫", "ねこ", "2 n", "", 1999799, gloss("shamisen"), 1),
        term("猫", "ねこ", "forms", "", 1999798, """["猫（★）"]""", 1),
        term("ネコ", "ネコ", "1 n", "", -10200, gloss("cat (esp. the domestic cat, Felis catus)", "feline"), 1),
        term("泥棒猫", "どろぼうねこ", "1 n", "", -200, gloss("cat burglar"), 9),
        term("キャット", "キャット", "1 n", "", -200, gloss("cat"), 2),
        term("子猫", "こねこ", "1 n", "", 1999800, gloss("kitten", "kitty cat"), 3),
        term("犬", "いぬ", "1 n", "", 1999800, gloss("dog (Canis (lupus) familiaris)"), 4),
        term("名前", "なまえ", "1 n", "", 1999800, gloss("name"), 5),
        term("名前", "なまえ", "2 n", "", 1999799, gloss("given name"), 5),
        term("滑", "なめ", "1 n", "", -200, gloss("slime"), 6),
        term("名", "な", "1 n", "", 1999800, gloss("name", "reputation"), 7),
        term("食べる", "たべる", "1 v1 vt", "v1", 1999800, gloss("to eat"), 8),
        term("食べる", "たべる", "2 v1 vt", "v1", 1999799, gloss("to live on (e.g. a salary)", "to subsist on"), 8),
        term("食べ物", "たべもの", "1 n", "", 1999800, gloss("food"), 10),
        term("橋", "はし", "1 n", "", 1999800, gloss("bridge"), 11),
        term("箸", "はし", "1 n", "", 1999800, gloss("chopsticks"), 12),
        term("端", "はし", "1 n", "", 999800, gloss("edge", "tip"), 13),
        term("漢字", "かんじ", "1 n", "", 1999800, gloss("kanji", "Chinese characters"), 14),
        term("感じ", "かんじ", "1 n", "", 1999800, gloss("feeling", "sense"), 15),
    )

    @Before fun setUp() {
        db = DictionaryDb(ApplicationProvider.getApplicationContext(), null)
        importYomitanZip(zip("JMdict", fixture), db)
        search = DictSearch(db, deinflector)
    }

    @After fun tearDown() = db.close()

    private fun top(q: String, n: Int = 5) = search.search(q).take(n).map { it.expression }

    @Test fun japaneseExactBeforePrefix() {
        val r = top("たべる")
        assertEquals("食べる", r.first())
        assertEquals(listOf("猫"), top("ねこ").take(1))
        assertTrue("子猫" in top("子", 10))
        assertEquals("猫", top("猫").first())
        assertEquals("猫", top("ネコ").first())
    }

    @Test fun deinflectedFormFindsDictionaryForm() {
        val hits = search.search("食べた")
        assertEquals("食べる", hits.first().expression)
        assertEquals(MatchKind.DEINFLECTED, hits.first().kind)
    }

    @Test fun prefixMatchesComeAfterExactOnes() {
        val hits = search.search("たべ")
        // たべ is also the stem of たべる, so that one counts as a deinflected exact match.
        assertEquals(listOf("食べる", "食べ物"), hits.map { it.expression })
        assertEquals(listOf(MatchKind.DEINFLECTED, MatchKind.PREFIX), hits.map { it.kind })
    }

    @Test fun romajiSearchesAsKana() {
        assertEquals("猫", top("neko").first())
        assertEquals("食べる", top("taberu").first())
        assertEquals("食べる", top("tabeta").first())
        assertEquals(listOf("橋", "箸", "端"), top("hashi", 3))
    }

    @Test fun englishFindsWordsAndOrdersExactGlossFirst() {
        val r = top("cat", 6)
        assertEquals("猫", r.first())
        // Ranking combines match kind and commonness: a common word whose gloss contains "cat" may precede a rarer exact one.
        assertTrue(top("cat", 50).containsAll(listOf("キャット", "子猫")))
        assertEquals("犬", top("dog").first())
        assertEquals("食べる", top("eat").first())
        assertEquals("食べる", top("to eat").first())
        assertEquals("食べる", top("eats").first())
        assertEquals("子猫", top("kitten").first())
    }

    @Test fun nameIsEnglishNotNameInRomaji() {
        assertEquals("名前", top("name").first())
    }

    @Test fun matchingBothWaysComesFirst() {
        val hits = search.search("kanji")
        assertEquals("漢字", hits.first().expression)
        assertTrue(hits.first().bothWays)
        assertTrue(hits.map { it.expression }.contains("感じ"))
    }

    @Test fun oneResultPerWord() {
        val hits = search.search("cat")
        assertEquals(1, hits.count { it.sequence == 1 })
        val cat = hits.first()
        assertEquals("猫", cat.expression)
        assertEquals("ねこ", cat.reading)
        assertTrue(cat.common)
    }

    @Test fun phraseThenAllWords() {
        assertEquals("名前", top("given name").first())
        assertTrue(search.search("name given").any { it.expression == "名前" })
    }

    @Test fun describeGivesPartsOfSpeechAndFirstGlosses() {
        val d = search.describe(search.search("taberu").first())
        assertEquals(listOf("Ichidan verb", "Transitive"), d.partsOfSpeech)
        assertEquals("to eat; to live on (e.g. a salary); to subsist on", d.glosses)
    }

    @Test fun entryResultsKeepTheSenseRowsAndTheFormsRowLast() {
        val r = search.search("neko").first().let { search.entryResults(it.expression, it.reading) }
        assertEquals(1, r.size)
        val senses = r.first().senses
        assertEquals(listOf("1 n", "2 n", "forms"), senses.map { it.definitionTags.joinToString(" ") })
        assertEquals(listOf("cat (esp. the domestic cat, Felis catus)", "feline"), app.shiori.overlay.glossaryPlainLines(senses[0].glossaryJson))
        assertEquals(listOf("shamisen"), app.shiori.overlay.glossaryPlainLines(senses[1].glossaryJson))
        assertEquals(senses[0], r.first().entry)
    }

    @Test fun aSearchForAnInflectedFormCarriesTheUndoneSteps() {
        val hit = search.search("食べなかった").first()
        assertEquals("食べる", hit.expression)
        assertTrue(hit.inflection.isNotEmpty())
        val shown = search.entryResults(hit.expression, hit.reading, hit.inflection)
        assertEquals(hit.inflection.joinToString(" « "), shown.first().inflection)
        assertTrue(search.search("食べる").first().inflection.isEmpty())
    }

    @Test fun noResults() {
        assertTrue(search.search("zzzzzz").isEmpty())
        assertTrue(search.search("").isEmpty())
        assertTrue(search.search("存在しない言葉").isEmpty())
    }

    @Test fun disabledDictionariesAreNotSearched() {
        db.setEnabled("JMdict", false)
        assertTrue(search.search("cat").isEmpty())
        assertTrue(search.search("猫").isEmpty())
    }

    @Test fun deleteRemovesTheIndexRows() {
        db.delete("JMdict")
        val n = db.db.rawQuery("SELECT COUNT(*) FROM gloss_fts", null).use { it.moveToFirst(); it.getLong(0) }
        assertEquals(0L, n)
        importYomitanZip(zip("JMdict", fixture), db)
        assertEquals("猫", top("cat").first())
    }

    @Test fun reimportReplacesTheIndexRows() {
        val before = db.db.rawQuery("SELECT COUNT(*) FROM gloss_fts", null).use { it.moveToFirst(); it.getLong(0) }
        importYomitanZip(zip("JMdict", fixture), db)
        val after = db.db.rawQuery("SELECT COUNT(*) FROM gloss_fts", null).use { it.moveToFirst(); it.getLong(0) }
        assertEquals(before, after)
        assertTrue(before > 0)
        assertFalse(search.search("cat").isEmpty())
    }

    @Test fun backfillIndexesRowsThatWereImportedBeforeTheIndexExisted() {
        // As after an upgrade: terms exist, the index is empty and the backfill row says how far to go.
        db.db.execSQL("DELETE FROM gloss_fts")
        val last = db.db.rawQuery("SELECT MAX(rowid) FROM terms", null).use { it.moveToFirst(); it.getLong(0) }
        db.db.execSQL("INSERT INTO gloss_backfill(id, next_rowid, last_rowid) VALUES(1, 0, ?)", arrayOf<Any>(last))
        assertTrue(search.search("cat").none { it.kind == MatchKind.EXACT && it.expression == "犬" })
        val indexer = GlossIndexer(db, CoroutineScope(SupervisorJob()))
        runBlocking { indexer.buildMissing(batch = 5) }
        assertEquals(100, indexer.percent.value)
        assertEquals("猫", top("cat").first())
        assertEquals("犬", top("dog").first())
        // Done once: the state row is gone and a second run does nothing.
        val left = db.db.rawQuery("SELECT COUNT(*) FROM gloss_backfill", null).use { it.moveToFirst(); it.getLong(0) }
        assertEquals(0L, left)
        runBlocking { indexer.buildMissing(batch = 5) }
        assertEquals(100, indexer.percent.value)
    }

    @Test fun startBuildsTheIndexInTheGivenScopeAndOnlyOnce() {
        db.db.execSQL("DELETE FROM gloss_fts")
        val last = db.db.rawQuery("SELECT MAX(rowid) FROM terms", null).use { it.moveToFirst(); it.getLong(0) }
        db.db.execSQL("INSERT INTO gloss_backfill(id, next_rowid, last_rowid) VALUES(1, 0, ?)", arrayOf<Any>(last))
        val scope = CoroutineScope(SupervisorJob())
        val indexer = GlossIndexer(db, scope, kotlinx.coroutines.Dispatchers.IO)
        indexer.start()
        indexer.start() // running or done: no second build
        val deadline = System.currentTimeMillis() + 10_000
        while (indexer.percent.value != 100 && System.currentTimeMillis() < deadline) Thread.sleep(20)
        assertEquals(100, indexer.percent.value)
        assertEquals("猫", top("cat").first())
        scope.cancel()
    }
}

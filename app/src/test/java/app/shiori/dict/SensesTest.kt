package app.shiori.dict

import androidx.test.core.app.ApplicationProvider
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A word whose dictionary keeps one row per sense (yomitan JMdict) is one result carrying all its rows. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SensesTest {
    private lateinit var db: DictionaryDb
    private lateinit var lookup: Lookup
    private lateinit var search: DictSearch

    @Before fun setUp() {
        db = DictionaryDb(ApplicationProvider.getApplicationContext(), null)
        val deinflector = Deinflector(File("src/main/assets/japanese-transforms.json").readText())
        lookup = Lookup(db, deinflector)
        search = DictSearch(db, deinflector)
        PerSenseFixture.import(db)
    }

    @After fun tearDown() = db.close()

    private fun gloss(e: TermEntry) = app.shiori.overlay.glossaryPlainLines(e.glossaryJson)

    @Test fun `the sense rows of a word are one result, in sense order, forms row last`() {
        val r = lookup.at("猫です", 0)
        assertEquals(1, r.size)
        val result = r.single()
        assertEquals("猫", result.entry.expression)
        assertEquals("ねこ", result.entry.reading)
        assertEquals("猫", result.matched)
        // The five rows were imported out of order.
        assertEquals(listOf("1 n", "2 n", "3 n", "4 abbr n", "forms"), result.senses.map { it.definitionTags.joinToString(" ") })
        assertEquals(result.senses.first(), result.entry)
        assertEquals(listOf("cat (esp. the domestic cat, Felis catus)", "feline"), gloss(result.senses[0]))
        assertEquals(listOf("shamisen"), gloss(result.senses[1]))
        assertEquals(listOf("geisha"), gloss(result.senses[2]))
        assertEquals("wheelbarrow", gloss(result.senses[3]).first())
        assertEquals(listOf("猫（★）", "ネコ"), gloss(result.senses[4]))
        assertEquals(1999800, result.entry.score)
        assertTrue(result.senses.last().isFormsRow)
        assertEquals(listOf(false, false, false, false, true), result.senses.map { it.isFormsRow })
    }

    @Test fun `a deinflected form keeps every sense of the verb`() {
        val r = lookup.at("食べた", 0).single()
        assertEquals("食べる", r.entry.expression)
        assertEquals("食べた", r.matched)
        assertEquals(listOf("to eat"), gloss(r.senses[0]))
        assertEquals("to live on (e.g. a salary)", gloss(r.senses[1]).first())
        assertEquals(2, r.senses.size)
    }

    @Test fun `a deinflected form only keeps the senses whose word class fits`() {
        // 走る (made-up fixture): sense 1 is a godan verb, sense 2 a noun that cannot be conjugated.
        assertEquals(2, lookup.at("走る", 0).single().senses.size)
        val r = lookup.at("走った", 0).single()
        assertEquals("走った", r.matched)
        assertEquals(listOf("to run"), gloss(r.senses.single()))
    }

    @Test fun `a dictionary with one row per word has the entry as its only sense`() {
        PerSenseFixture.import(
            db, "Single",
            listOf(PerSenseFixture.term("犬", "いぬ", "", "", 0, """"dog"""", 99)),
        )
        val r = lookup.at("犬", 0).single()
        assertEquals(listOf(r.entry), r.senses)
        // The default of the model, used by every other test and caller that builds a result by hand.
        assertEquals(listOf(r.entry), LookupResult(r.entry, "犬", emptyList(), emptyList()).senses)
    }

    @Test fun `each dictionary has its own result with its own senses`() {
        PerSenseFixture.import(
            db, "Mono",
            listOf(PerSenseFixture.term("猫", "ねこ", "", "", 5, """"a small furry animal"""", 123)),
        )
        val r = lookup.at("猫", 0)
        assertEquals(listOf(PerSenseFixture.JMDICT, "Mono"), r.map { it.entry.dictionary })
        assertEquals(5, r[0].senses.size)
        assertEquals(1, r[1].senses.size)
    }

    @Test fun `ordering uses the sense number, not the text, then the score`() {
        fun row(tags: List<String>, score: Int) = TermEntry("x", "x", emptySet(), score, "[]", 1, "D", tags)
        val ordered = orderSenses(
            listOf(
                row(listOf("forms"), 100), row(listOf("10", "n"), 90), row(listOf("n", "2"), 91), row(listOf("1", "n"), 10),
                row(emptyList(), 50), row(emptyList(), 60),
            ),
        )
        assertEquals(listOf(listOf("1", "n"), listOf("n", "2"), listOf("10", "n"), emptyList(), emptyList(), listOf("forms")), ordered.map { it.definitionTags })
        // Rows without a number come after the numbered ones, higher score first.
        assertEquals(listOf(60, 50), ordered.filter { it.definitionTags.isEmpty() }.map { it.score })
    }

    @Test fun `the dictionary tab groups the same way and lists the senses of each entry`() {
        val hit = search.search("neko").first()
        val results = search.entryResults(hit.expression, hit.reading)
        assertEquals(1, results.size)
        assertEquals(listOf("1 n", "2 n", "3 n", "4 abbr n", "forms"), results.single().senses.map { it.definitionTags.joinToString(" ") })
        val d = search.describe(hit)
        assertEquals("cat (esp. the domestic cat, Felis catus); feline; shamisen", d.glosses)
        assertFalse(d.partsOfSpeech.isEmpty())
    }
}

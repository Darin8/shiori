package app.shiori.anki

import androidx.test.core.app.ApplicationProvider
import app.shiori.dict.Deinflector
import app.shiori.dict.DictionaryDb
import app.shiori.dict.Lookup
import app.shiori.dict.PerSenseFixture
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The card of a word from a per-sense dictionary (yomitan JMdict: one row per sense). Expected strings follow
 * jp-mining-note yomichan_templates/bottom.txt (master): `_jpmn-get-primary-definition-value` prints, for every entry of
 * `definition.definitions` in the primary dictionary, `<li data-details="{{dictionary}}">` + `_jpmn-glossary-single`, and
 * `_jpmn-glossary-single2` prints that definition's own `definitionTags` (every tag, `redundant` or not, each as
 * `dict-group__tag--name`), then the dictionary tag, then `dict-group__glossary`. Yomitan (translator.js) gives each
 * term-bank row its own definition, ordered by score descending, so sense 1 comes first and the `forms` row last.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CardBuilderSensesTest {
    private lateinit var db: DictionaryDb
    private lateinit var lookup: Lookup

    @Before fun setUp() {
        db = DictionaryDb(ApplicationProvider.getApplicationContext(), null)
        lookup = Lookup(db, Deinflector(File("src/main/assets/japanese-transforms.json").readText()))
        PerSenseFixture.import(db)
    }

    @After fun tearDown() = db.close()

    private fun tag(name: String) =
        "<span class=\"dict-group__tag dict-group__tag--name\"><span class=\"dict-group__tag-inner\">$name</span></span>"

    private val dictTag =
        "<span class=\"dict-group__tag dict-group__tag--dict\"><span class=\"dict-group__tag-inner\">JMdict [2026-11-11]</span></span>"

    private fun li(tags: List<String>, glossary: String) =
        "<li data-details=\"JMdict [2026-11-11]\"><span class=\"dict-group__tag-list\">" + tags.joinToString("") { tag(it) } + dictTag +
            "</span><span class=\"dict-group__glossary\">$glossary</span></li>"

    private fun fields(line: String, at: Int): Map<String, String> {
        val result = lookup.at(line, at).first()
        return buildFields(CardInput(result, line, at, ""), listOf("PrimaryDefinition", "SecondaryDefinition", "UtilityDictionaries", "Word"))
    }

    @Test fun `every sense row is its own li with its own tags, the forms row last`() {
        val primary = fields("猫がいる", 0).getValue("PrimaryDefinition")
        val items = listItems(primary)
        assertEquals(5, items.size)
        assertTrue(primary.startsWith("<ol><li ") && primary.endsWith("</li></ol>"))
        // Repeated tags are kept on every li (the template does not look at Yomitan's `redundant` flag).
        assertEquals(li(listOf("1", "n"), formatted("cat (esp. the domestic cat, Felis catus)", "feline")), items[0])
        assertEquals(li(listOf("2", "n"), formatted("shamisen")), items[1])
        assertEquals(li(listOf("3", "n"), formatted("geisha")), items[2])
        assertTrue(items[3].contains(tag("4")) && items[3].contains(tag("abbr")) && items[3].contains("wheelbarrow"))
        // The forms row is a definition like the others: a plain-string glossary, items joined by " | ".
        assertEquals(li(listOf("forms"), "猫（★） | ネコ"), items[4])
        assertEquals(primary, "<ol>" + items.joinToString("") + "</ol>")
    }

    @Test fun `other fields stay empty for a bilingual primary dictionary`() {
        val f = fields("猫がいる", 0)
        assertEquals("", f.getValue("SecondaryDefinition"))
        assertEquals("", f.getValue("UtilityDictionaries"))
        assertEquals("猫", f.getValue("Word"))
    }

    @Test fun `an inflected verb lists both senses`() {
        val primary = fields("よく食べた", 2).getValue("PrimaryDefinition")
        val items = listItems(primary)
        assertEquals(2, items.size)
        assertTrue(items[0].contains(tag("1")) && items[0].contains(tag("v1")) && items[0].contains(tag("vt")))
        assertTrue(items[1].contains(tag("2")) && items[1].contains("to live on (e.g. a salary)"))
    }

    /** The `<li>` elements of the `<ol>` (an li contains the glossary's own li, so split on the opening tags). */
    private fun listItems(html: String) = html.removePrefix("<ol>").removeSuffix("</ol>").split(Regex("(?=<li data-details=)")).filter { it.isNotEmpty() }

    /** What Yomitan's structured-content renderer makes of a glossary `<ul>` with these lines (as in the Jitendex reference notes). */
    private fun formatted(vararg lines: String): String {
        val items = lines.joinToString("") { "<li>$it</li>" }
        return "<span><ul data-sc-content=\"glossary\" lang=\"en\" style=\"list-style-type: circle;\">$items</ul></span>"
    }
}

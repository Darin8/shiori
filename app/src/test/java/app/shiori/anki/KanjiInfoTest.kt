package app.shiori.anki

import app.shiori.dict.LookupResult
import app.shiori.dict.TermEntry
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.GZIPOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KanjiInfoTest {
    private val asset = File("src/main/assets/$KANJI_FACTS_ASSET")

    private fun gzip(text: String): ByteArray = ByteArrayOutputStream().also { out ->
        GZIPOutputStream(out).use { it.write(text.toByteArray()) }
    }.toByteArray()

    @Test fun kanjiInSkipsKanaTagsAndRepeats() {
        assertEquals(listOf("宣", "伝"), kanjiIn("<b>宣伝</b>する宣"))
        assertEquals(emptyList<String>(), kanjiIn("ひらがな カタカナ"))
    }

    @Test fun kanjiInKeepsCharactersOutsideTheBasicPlane() {
        assertEquals(listOf("𠮟"), kanjiIn("𠮟る"))
    }

    @Test fun storySearchMatchesTheKanjiFieldExactly() {
        assertEquals("(kanji:宣 OR kanji:伝)", kanjiStorySearch(listOf("宣", "伝")))
    }

    @Test fun storiesPreferTheUsersOwnThenHeisigThenKoohii() {
        val names = listOf("kanji", "keyword", "myStory", "heisigStory", "koohiiStory1", "koohiiStory2")
        val stories = kanjiStories(
            listOf(
                AnkiNote(names, listOf("宣", "proclaim", "mine", "heisig", "koohii", "")),
                AnkiNote(names, listOf(" 伝 ", "transmit", " ", "", "koohii", "")),
                AnkiNote(names, listOf("口", "mouth", "", "", "", "")),
                AnkiNote(listOf("Word", "Reading"), listOf("宣伝", "せんでん")),
            ),
        )
        assertEquals(KanjiStory("proclaim", "mine"), stories["宣"])
        assertEquals(KanjiStory("transmit", "koohii"), stories["伝"])
        assertEquals(KanjiStory("mouth", ""), stories["口"])
        assertEquals(3, stories.size)
    }

    @Test fun aShortHeisigStoryIsFollowedByTheKoohiiOne() {
        val names = listOf("kanji", "keyword", "myStory", "heisigStory", "koohiiStory1", "koohiiStory2")
        fun story(own: String, heisig: String, koohii1: String, koohii2: String) =
            kanjiStories(listOf(AnkiNote(names, listOf("息", "breath", own, heisig, koohii1, koohii2)))).getValue("息").story
        val short = "<i>" + "x".repeat(59) + "</i>"
        val long = "x".repeat(60)
        assertEquals("$short<br>koohii", story("", short, "koohii", "second"))
        assertEquals("$short<br>second", story("", short, " ", "second"))
        assertEquals(short, story("", short, "", ""))
        assertEquals(long, story("", long, "koohii", ""))
        assertEquals("mine", story("mine", short, "koohii", ""))
    }

    @Test fun lookupReturnsOnlyTheKanjiAsked() {
        val facts = KanjiFacts { ByteArrayInputStream(gzip("一\t<svg/>\t<div>one</div>\n二\t<svg>2</svg>\t<div>two</div>\n")) }
        assertEquals(mapOf("二" to KanjiFact("<svg>2</svg>", "<div>two</div>")), facts.lookup(listOf("二", "三")))
        assertEquals(emptyMap<String, KanjiFact>(), facts.lookup(emptyList()))
    }

    /** The field must equal what the Python builder writes on the desktop (fixture made with the same asset and stories). */
    @Test fun fieldMatchesTheDesktopBuilder() {
        val kanji = kanjiIn("<b>宣伝</b>する")
        val names = listOf("kanji", "keyword", "myStory", "heisigStory", "koohiiStory1", "koohiiStory2")
        val stories = kanjiStories(
            listOf(
                AnkiNote(names, listOf("宣", "<b>proclaim</b> &amp; say", "From the <i>housetops</i>,<div><a href=\"x\">loudly</a> <b>proclaim</b></div><div><br></div>", "", "", "")),
                AnkiNote(names, listOf("伝", "transmit", "<br>", "Person . . . <i>rising cloud</i>.", "", "A <span>person</span> tells.")),
            ),
        )
        val html = kanjiInfoHtml(kanji, KanjiFacts { asset.inputStream() }.lookup(kanji), stories)
        val expected = javaClass.getResourceAsStream("/kanji-info/senden.html")!!.reader().readText()
        assertEquals(expected, html)
        assertTrue(html.contains("<div class=\"ki-kw\">proclaim &amp; say</div>"))
        assertTrue(html.contains("From the <i>housetops</i>,<br>loudly <b>proclaim</b></div>"))
        assertTrue(html.contains("Person . . . <i>rising cloud</i>.<br>A person tells.</div>"))
    }

    @Test fun anEmptierNoteForTheSameKanjiDoesNotReplaceAFullerOne() {
        val names = listOf("kanji", "keyword", "myStory", "heisigStory")
        val full = AnkiNote(names, listOf("宣", "proclaim", "mine", ""))
        val heisig = AnkiNote(names, listOf("宣", "proclaim", "&nbsp;", "heisig"))
        val bare = AnkiNote(listOf("kanji", "reading"), listOf("宣", "セン"))
        for (notes in listOf(listOf(full, heisig, bare), listOf(bare, heisig, full))) {
            assertEquals(mapOf("宣" to KanjiStory("proclaim", "mine")), kanjiStories(notes))
        }
        assertEquals(emptyMap<String, KanjiStory>(), kanjiStories(listOf(bare)))
    }

    @Test fun partsUseTheRealRadicalForms() {
        val facts = KanjiFacts { asset.inputStream() }.lookup(listOf("海", "持", "花", "込"))
        fun parts(k: String) = facts.getValue(k).rows.substringAfter("Parts</span><span lang=\"ja\">").substringBefore("<").split(" ")
        assertTrue("氵" in parts("海"))
        assertTrue("扌" in parts("持"))
        assertTrue(parts("花").containsAll(listOf("艹", "亻")))
        assertTrue("⻌" in parts("込"))
    }

    @Test fun kanjiWithoutFactsAreLeftOut() {
        assertEquals("", kanjiInfoHtml(listOf("宣"), emptyMap(), emptyMap()))
    }

    @Test fun buildFieldsFillsKanjiInfoWhenTheNoteTypeHasIt() {
        val entry = TermEntry("宣伝", "せんでん", emptySet(), 0, "[]", 0, "JMdict")
        val input = CardInput(
            LookupResult(entry, "宣伝", emptyList(), emptyList()),
            line = "", matchStart = 0, pictureFileName = "", kanjiInfo = "<div class=\"ki\"></div>",
        )
        assertEquals("<div class=\"ki\"></div>", buildFields(input, listOf("Word", KANJI_INFO_FIELD))[KANJI_INFO_FIELD])
    }
}

package app.shiori.anki

import app.shiori.dict.toHiragana

import java.io.File
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class KnownWordsTest {
    @get:Rule val folder = TemporaryFolder()

    private class FakeSource : KnownNoteSource {
        var problem: String? = null
        var failure: AnkiReadException? = null
        val decks = mutableMapOf<String, List<AnkiNote>>()
        var reads = 0

        override fun accessProblem() = problem
        override fun deckNames() = decks.keys.toList()
        override fun fieldNames() = decks.values.flatten().flatMap { it.fieldNames }.distinct()
        override fun notes(deck: String): List<AnkiNote> {
            reads++
            failure?.let { throw it }
            return decks[deck].orEmpty()
        }
    }

    private class MemorySettings(var value: KnownWordsSettings = KnownWordsSettings()) : KnownWordsSettingsStore {
        override fun load() = value
        override fun save(settings: KnownWordsSettings) { value = settings }
    }

    private val vocab = listOf("Word", "Reading")
    private fun note(word: String, fields: List<String> = vocab) = AnkiNote(fields, listOf(word, "x"))

    private fun TestScope.known(
        source: FakeSource,
        settings: MemorySettings = MemorySettings(KnownWordsSettings(setOf("Mining"))),
        file: File = File(folder.root, "known.txt"),
        now: () -> Long = { 1_000L },
    ) = KnownWords(KnownWordsFile(file), source, settings, this, StandardTestDispatcher(testScheduler), now)

    @Test fun cleansHtmlFuriganaAndWhitespace() {
        assertEquals("漢字", cleanNoteWord(" <b>漢字</b>&nbsp;"))
        assertEquals("漢字かな", cleanNoteWord("漢字[かんじ]かな"))
        assertEquals("猫犬", cleanNoteWord(" 猫[ねこ] 犬[いぬ]"))
        assertEquals("a&b", cleanNoteWord("a&amp;b[sound:x.mp3]"))
        assertEquals("", cleanNoteWord("<br> "))
    }

    @Test fun chosenFieldWinsThenTheUsualNamesThenTheFirstField() {
        assertEquals(1, wordFieldIndex(listOf("Meaning", "Reading"), "Reading"))
        assertEquals(2, wordFieldIndex(listOf("Meaning", "Audio", "expression"), ""))
        assertEquals(1, wordFieldIndex(listOf("Meaning", "Front", "Word"), ""))
        assertEquals(0, wordFieldIndex(listOf("Meaning", "Audio"), ""))
        assertEquals(0, wordFieldIndex(listOf("Meaning", "Audio"), "Missing"))
        assertNull(wordFieldIndex(emptyList(), ""))
    }

    @Test fun katakanaAndHiraganaMatchAndKanaEntriesMatchByReading() {
        val set = setOf(toHiragana("ネコ"), toHiragana("食べる"))
        assertTrue(isKnownWord(set, "ねこ", "ねこ"))
        assertTrue(isKnownWord(set, "ネコ", "ネコ"))
        assertTrue(isKnownWord(set, "食べる", "たべる"))
        assertTrue(isKnownWord(set, "ネコ", "ねこ"))
        assertFalse(isKnownWord(set, "猫", "ねこ"))
        assertFalse(isKnownWord(emptySet(), "ねこ", "ねこ"))
    }

    @Test fun deckSearchEscapesQuotes() {
        assertEquals("deck:\"Mining\"", deckSearch("Mining"))
        assertEquals("deck:\"a\\\"b\"", deckSearch("a\"b"))
    }

    @Test fun staleAfterSixHours() {
        assertTrue(isStale(null, 0))
        assertFalse(isStale(0, KnownWords.STALE_AFTER_MILLIS - 1))
        assertTrue(isStale(0, KnownWords.STALE_AFTER_MILLIS))
    }

    @Test fun refreshReadsTheWordFieldOfEveryPickedDeck() = runTest {
        val source = FakeSource().apply {
            decks["Mining"] = listOf(note("<b>猫</b>"), note("ネコ"), note(""))
            decks["Other"] = listOf(note("犬"))
        }
        val k = known(source, MemorySettings(KnownWordsSettings(setOf("Mining"))))
        k.refresh()
        assertEquals(setOf("猫", "ねこ"), k.words.value)
        assertEquals(2, k.status.value.count)
        assertEquals(1_000L, k.status.value.readAtMillis)
        assertTrue(k.isKnown("猫", "ねこ"))
        assertFalse(k.isKnown("犬", "いぬ"))
    }

    @Test fun noDecksMeansNothingIsKnownAndAnkiIsNotAsked() = runTest {
        val source = FakeSource()
        val k = known(source, MemorySettings())
        k.refresh()
        assertTrue(k.words.value.isEmpty())
        assertEquals(0, source.reads)
        assertNull(k.status.value.readAtMillis)
    }

    @Test fun missingPermissionIsReportedAndKeepsTheWords() = runTest {
        val source = FakeSource().apply { decks["Mining"] = listOf(note("猫")) }
        val k = known(source)
        k.refresh()
        source.problem = "Allow AnkiDroid access"
        k.refresh()
        assertEquals("Allow AnkiDroid access", k.status.value.problem)
        assertEquals(setOf("猫"), k.words.value)
        source.problem = null
        k.refresh()
        assertNull(k.status.value.problem)
    }

    @Test fun failedReadKeepsTheWordsAndSaysWhy() = runTest {
        val source = FakeSource().apply { decks["Mining"] = listOf(note("猫")) }
        val k = known(source)
        k.refresh()
        source.failure = AnkiReadException("AnkiDroid error")
        k.refresh()
        assertEquals("AnkiDroid error", k.status.value.problem)
        assertEquals(setOf("猫"), k.words.value)
        assertFalse(k.status.value.refreshing)
    }

    @Test fun startLoadsTheSavedWordsAndSkipsAFreshRead() = runTest {
        val file = File(folder.root, "known.txt")
        val source = FakeSource().apply { decks["Mining"] = listOf(note("猫")) }
        known(source, file = file, now = { 5_000L }).refresh()
        val second = FakeSource().apply { decks["Mining"] = listOf(note("犬")) }
        val k = known(second, file = file, now = { 6_000L })
        k.start()
        assertEquals(setOf("猫"), k.words.value)
        assertEquals(0, second.reads)
        assertEquals(5_000L, k.status.value.readAtMillis)
    }

    @Test fun startReadsAgainOnceTheSavedWordsAreStale() = runTest {
        val file = File(folder.root, "known.txt")
        known(FakeSource().apply { decks["Mining"] = listOf(note("猫")) }, file = file, now = { 0L }).refresh()
        val second = FakeSource().apply { decks["Mining"] = listOf(note("犬")) }
        val k = known(second, file = file, now = { KnownWords.STALE_AFTER_MILLIS })
        k.start()
        assertEquals(setOf("犬"), k.words.value)
    }

    @Test fun changingTheDecksSavesThemAndRefreshes() = runTest {
        val source = FakeSource().apply { decks["Other"] = listOf(note("犬")) }
        val settings = MemorySettings()
        val k = known(source, settings)
        k.setDecks(setOf("Other"))
        advanceUntilIdle()
        assertEquals(setOf("Other"), settings.value.decks)
        assertEquals(setOf("犬"), k.words.value)
    }

    @Test fun changingTheFieldReReadsWithIt() = runTest {
        val source = FakeSource().apply {
            decks["Mining"] = listOf(AnkiNote(listOf("Word", "Reading"), listOf("猫", "ねこ")))
        }
        val k = known(source)
        k.setField("Reading")
        advanceUntilIdle()
        assertEquals(setOf("ねこ"), k.words.value)
    }

    @Test fun fileRoundTripsAndIgnoresAGarbledHeader() {
        val f = File(folder.root, "words.txt")
        val store = KnownWordsFile(f)
        assertNull(store.load())
        store.save(KnownWordsFile.Snapshot(setOf("猫", "ねこ"), 42L))
        val loaded = store.load()!!
        assertEquals(setOf("猫", "ねこ"), loaded.words)
        assertEquals(42L, loaded.readAtMillis)
        f.writeText("oops\n猫\n")
        assertNull(store.load())
    }
}

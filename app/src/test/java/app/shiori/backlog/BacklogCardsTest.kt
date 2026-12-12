package app.shiori.backlog

import android.graphics.Bitmap
import app.shiori.anki.AnkiAddFlow
import app.shiori.anki.AnkiCardStore
import app.shiori.anki.AnkiTarget
import app.shiori.anki.CardInput
import app.shiori.dict.LookupResult
import app.shiori.dict.TermEntry
import java.io.File
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BacklogCardsTest {
    private class FakeStore : AnkiCardStore {
        val added = mutableListOf<CardInput>()
        override fun target() = AnkiTarget.Ok(1, 2, listOf("Word"))
        override fun isDuplicate(t: AnkiTarget.Ok, key: String) = false
        override fun add(t: AnkiTarget.Ok, input: CardInput, frame: Bitmap?): Long? { added += input; return 1L }
    }

    private val result = LookupResult(TermEntry("猫", "ねこ", emptySet(), 0, "[]", 1, "dict", emptyList()), "猫", emptyList(), emptyList())
    private val entry = BacklogEntry(7, "彼は走った。\n猫がいる。", 0, 0, true)
    private val store = FakeStore()
    private val copy = File("copy.m4a")

    private fun TestScope.cards() = BacklogCards(
        AnkiAddFlow(store, StandardTestDispatcher(testScheduler)), screenshot = { null }, voiceCopy = { copy },
    )

    @Test fun `the card gets the sentence around the word and the voice copy`() = runTest {
        assertTrue(cards().add(result, entry, entry.text.indexOf("猫")))
        val input = store.added.single()
        assertEquals("猫がいる。", input.line)
        assertEquals(0, input.matchStart)
        assertEquals(copy, input.sentenceAudio)
    }

    @Test fun `the match start is relative to the sentence`() = runTest {
        cards().add(result, entry, entry.text.indexOf("走"))
        val input = store.added.single()
        assertEquals("彼は走った。", input.line)
        assertEquals(2, input.matchStart)
    }

    @Test fun `an entry without a voice clip adds without audio`() = runTest {
        val c = BacklogCards(AnkiAddFlow(store, StandardTestDispatcher(testScheduler)), { null }, { null })
        assertTrue(c.add(result, entry.copy(hasAudio = false), 0))
        assertEquals(null, store.added.single().sentenceAudio)
    }
}

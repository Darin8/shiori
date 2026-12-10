package app.shiori.anki

import android.graphics.Bitmap
import app.shiori.dict.LookupResult
import app.shiori.dict.TermEntry
import app.shiori.overlay.AddState
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AnkiAddFlowTest {
    private class FakeStore(var target: AnkiTarget) : AnkiCardStore {
        var targetCalls = 0
        var duplicate = false
        var addResult: Long? = 1L
        val added = mutableListOf<CardInput>()
        var addedWithFrame: Bitmap? = null

        override fun target(): AnkiTarget { targetCalls++; return target }
        override fun isDuplicate(t: AnkiTarget.Ok, key: String) = duplicate
        override fun add(t: AnkiTarget.Ok, input: CardInput, frame: Bitmap?): Long? {
            added += input
            addedWithFrame = frame
            return addResult
        }
    }

    private val ok = AnkiTarget.Ok(1, 2, listOf("Word"))
    private val result = LookupResult(TermEntry("猫", "ねこ", emptySet(), 0, "[]", 1, "dict", emptyList()), "猫", emptyList(), emptyList())

    private fun TestScope.flow(store: AnkiCardStore) = AnkiAddFlow(store, StandardTestDispatcher(testScheduler))

    @Test fun readyWhenTheTargetIsOkAndTheWordIsNew() = runTest {
        assertEquals(AddState.READY to null, flow(FakeStore(ok)).state(result))
    }

    @Test fun duplicateWhenTheCollectionHasTheWord() = runTest {
        val store = FakeStore(ok).apply { duplicate = true }
        assertEquals(AddState.DUPLICATE to null, flow(store).state(result))
    }

    @Test fun unavailableCarriesTheTargetsLabel() = runTest {
        val store = FakeStore(AnkiTarget.Unavailable("Deck missing"))
        assertEquals(AddState.UNAVAILABLE to "Deck missing", flow(store).state(result))
    }

    @Test fun theTargetIsLookedUpOnceUntilInvalidated() = runTest {
        val store = FakeStore(ok)
        val f = flow(store)
        f.state(result); f.state(result); f.add(result, "s", 0, null)
        assertEquals(1, store.targetCalls)
        f.invalidate()
        f.state(result)
        assertEquals(2, store.targetCalls)
    }

    @Test fun addPassesTheSentenceAndClampsTheMatchStart() = runTest {
        val store = FakeStore(ok)
        assertTrue(flow(store).add(result, "吾輩は猫である", -3, null))
        assertEquals(CardInput(result, "吾輩は猫である", 0, ""), store.added.single())
        assertEquals(null, store.addedWithFrame)
    }

    @Test fun addPassesTheVoiceLineOn() = runTest {
        val store = FakeStore(ok)
        val voice = java.io.File("voice.m4a")
        assertTrue(flow(store).add(result, "s", 0, null, voice))
        assertEquals(voice, store.added.single().sentenceAudio)
    }

    @Test fun aFailedAddForgetsTheTarget() = runTest {
        val store = FakeStore(ok).apply { addResult = null }
        val f = flow(store)
        assertFalse(f.add(result, "s", 0, null))
        f.state(result)
        assertEquals(2, store.targetCalls)
    }

    @Test fun addIsRefusedWhileTheTargetIsUnavailable() = runTest {
        val store = FakeStore(AnkiTarget.Unavailable("AnkiDroid missing"))
        assertFalse(flow(store).add(result, "s", 0, null))
        assertTrue(store.added.isEmpty())
    }
}

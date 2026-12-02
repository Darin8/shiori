package app.shiori.translate

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class TranslationTest {
    private val jaEn = LanguagePair("ja", "en")

    private class FakeEngine(
        override val id: String,
        var available: Boolean = true,
        val fail: Boolean = false,
    ) : Translator {
        var calls = 0
        override val displayName = id
        override val kind = EngineKind.SERVER
        override fun isAvailable() = available
        override fun supports(pair: LanguagePair) = pair.source == "ja"
        override suspend fun translate(request: TranslationRequest): String {
            calls++
            if (fail) throw RuntimeException("$id broke")
            return "[$id] ${request.text}"
        }
    }

    private suspend fun assertFails(block: suspend () -> Unit) {
        try { block(); fail("expected TranslationException") } catch (_: TranslationException) {}
    }

    @Test fun `uses first available engine and caches regardless of context`() = runTest {
        val a = FakeEngine("a", available = false)
        val b = FakeEngine("b")
        val service = TranslationService(listOf(a, b))
        assertEquals("[b] こんにちは", service.translate(TranslationRequest(" こんにちは ", jaEn)).text)
        val again = service.translate(TranslationRequest("こんにちは", jaEn, history = listOf(ContextRing.Pair("x", "y", 0, "ja", "en"))))
        assertTrue(again.fromCache)
        assertEquals(1, b.calls)
    }

    @Test fun `a book context is part of the cache key`() = runTest {
        val b = FakeEngine("b")
        val service = TranslationService(listOf(b))
        service.translate(TranslationRequest("いつもどおり", jaEn))
        assertFalse(service.translate(TranslationRequest("いつもどおり", jaEn, context = "ココの棚を見て")).fromCache)
        assertTrue(service.translate(TranslationRequest("いつもどおり", jaEn, context = "ココの棚を見て")).fromCache)
        assertEquals(2, b.calls)
    }

    @Test fun `falls back on failure and honors preferred engine`() = runTest {
        val nmt = FakeEngine("nmt")
        assertEquals("nmt", TranslationService(listOf(FakeEngine("llm", fail = true), nmt)).translate(TranslationRequest("猫", jaEn)).engineId)
        val other = FakeEngine("other")
        assertEquals("other", TranslationService(listOf(nmt, other)).translate(TranslationRequest("犬", jaEn), preferredId = "other").engineId)
    }

    @Test fun `reports when nothing can translate`() = runTest {
        assertFails { TranslationService(listOf(FakeEngine("a"))).translate(TranslationRequest("hi", LanguagePair("en", "ja"))) }
        assertFails { TranslationService(listOf(FakeEngine("x", fail = true))).translate(TranslationRequest("猫", jaEn)) }
        assertFails { TranslationService(emptyList()).translate(TranslationRequest("猫", jaEn)) }
    }

    @Test fun `llm translator builds prompt with history and glossary, then cleans output`() = runTest {
        var seen: List<ChatMessage> = emptyList()
        val backend = object : LlmBackend {
            override val isLoaded = true
            override suspend fun generate(messages: List<ChatMessage>, params: GenerationParams, onToken: (String) -> Unit): String {
                seen = messages
                return "<think>hmm</think>\nTranslation: \"I'm home!\""
            }
        }
        val llm = LlmTranslator("qwen", "Qwen", backend, setOf("ja", "en"))
        val history = listOf(ContextRing.Pair("おかえり", "Welcome back", 0, "ja", "en"))
        val out = llm.translate(TranslationRequest("ただいま！", jaEn, history = history, glossary = mapOf("ルフィ" to "Luffy")))
        assertEquals("I'm home!", out)
        assertEquals(ChatMessage.Role.SYSTEM, seen.first().role)
        assertTrue(seen.first().content.contains("ルフィ → Luffy"))
        assertTrue(seen.last().content.startsWith("Recent dialogue lines, for context only:\n- おかえり → Welcome back\n\n"))
        assertTrue(seen.last().content.endsWith("ただいま！"))
        assertFalse(llm.supports(LanguagePair("ja", "ja")))
    }

    @Test fun `mt-model prompt is a single user turn without history`() {
        val history = listOf(ContextRing.Pair("犬", "Dog", 0, "ja", "en"))
        val msgs = TranslationPrompt.build(TranslationRequest("猫", jaEn, history = history), PromptStyle.MT_MODEL)
        assertEquals(1, msgs.size)
        assertEquals("Translate the following segment into English, without additional explanation.\n\n猫", msgs.single().content)
    }

    @Test fun `server prompt puts the book context in place of the ring's dialogue block`() {
        val history = listOf(ContextRing.Pair("犬", "Dog", 0, "ja", "en"))
        val withCtx = TranslationPrompt.build(TranslationRequest("猫だ。", jaEn, history = history, context = "前の文。"), PromptStyle.GENERAL)
        val user = withCtx.last().content
        assertEquals("Text that comes before, for reference only (do not translate it):\n前の文。\n\nTranslate:\n猫だ。", user)
        assertFalse(user.contains("Recent dialogue"))
        val plain = TranslationPrompt.build(TranslationRequest("猫だ。", jaEn, history = history), PromptStyle.GENERAL).last().content
        assertEquals(ContextRing.block(history) + "Translate:\n猫だ。", plain)
    }

    @Test fun `a book request carries context and no game history`() {
        val r = app.shiori.bookRequest("猫だ。", "前の文。", jaEn)
        assertEquals("前の文。", r.context)
        assertTrue(r.history.isEmpty())
    }

    @Test fun `clean keeps quotes the source had and drops trailing notes`() {
        assertEquals("「Hello」", TranslationPrompt.clean("「Hello」", "「こんにちは」"))
        assertEquals("Hello", TranslationPrompt.clean("Hello\n\nNote: casual greeting.", "こんにちは"))
    }
}

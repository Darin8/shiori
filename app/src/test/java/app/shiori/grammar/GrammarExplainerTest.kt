package app.shiori.grammar

import app.shiori.translate.ChatMessage
import app.shiori.translate.GenerationParams
import app.shiori.translate.LlmBackend
import app.shiori.translate.TranslationException
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GrammarExplainerTest {
    private class FakeBackend(var reply: () -> String) : LlmBackend {
        var calls = 0
        var lastUser = ""
        override val isLoaded = true
        override suspend fun generate(messages: List<ChatMessage>, params: GenerationParams, onToken: (String) -> Unit): String {
            calls++
            lastUser = messages.last().content
            return reply()
        }
    }

    private val answer = """{"translation": "It's a test.", "points": [{"text": "なの", "pattern": "〜なの", "meaning": "explains", "explanation": "Gives a reason."}]}"""
    private val dir: File = Files.createTempDirectory("grammar").toFile()

    private fun explainer(backend: FakeBackend?) =
        GrammarExplainer(dir, server = { backend?.let { GrammarServer(it, "gemini-test", "English") } }, io = Dispatchers.Unconfined)

    @Test fun `an answer is kept and reused until asked again`() = runBlocking {
        val backend = FakeBackend { answer }
        val e = explainer(backend)
        val first = e.explain("実験なの", "前の行")
        assertEquals(GrammarResult.Explained(parseBreakdown(answer), "gemini-test"), first)
        assertTrue(backend.lastUser.contains("前の行"))
        assertEquals(first, explainer(backend).explain("実験なの", null))
        assertEquals(1, backend.calls)
        explainer(backend).explain("実験なの", null, fresh = true)
        assertEquals(2, backend.calls)
    }

    @Test fun `no server set up`() = runBlocking {
        assertEquals(GrammarResult.NoServer, explainer(null).explain("文", null))
    }

    @Test fun `an unreadable answer or a server error fails with a message`() = runBlocking {
        val backend = FakeBackend { "no json here" }
        assertTrue(explainer(backend).explain("文", null) is GrammarResult.Failed)
        backend.reply = { throw TranslationException("Server returned HTTP 429: quota") }
        val failed = explainer(backend).explain("文", null) as GrammarResult.Failed
        assertTrue(failed.message.contains("limiting requests"))
    }
}

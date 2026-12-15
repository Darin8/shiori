package app.shiori.translate

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.net.InetSocketAddress

class OpenAiCompatibleBackendTest {
    private fun server(status: Int, response: String, captured: MutableList<String>): HttpServer =
        HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/v1/chat/completions") { ex ->
                captured += ex.requestBody.readBytes().decodeToString()
                captured += ex.requestHeaders.getFirst("Authorization").orEmpty()
                val bytes = response.toByteArray()
                ex.sendResponseHeaders(status, bytes.size.toLong())
                ex.responseBody.use { it.write(bytes) }
            }
            start()
        }

    @Test fun `sends chat request and reads first choice`() = runTest {
        val captured = mutableListOf<String>()
        val srv = server(200, """{"choices":[{"message":{"role":"assistant","content":"Good morning"}}]}""", captured)
        try {
            val backend = OpenAiCompatibleBackend("http://127.0.0.1:${srv.address.port}", "qwen", apiKey = "k")
            val t = LlmTranslator("server", "Server", backend, setOf("ja", "en"))
            assertEquals("Good morning", t.translate(TranslationRequest("おはよう", LanguagePair("ja", "en"))))
            assertTrue(captured[0].contains("\"model\":\"qwen\""))
            assertTrue(captured[0].contains("おはよう"))
            assertEquals("Bearer k", captured[1])
        } finally {
            srv.stop(0)
        }
    }

    @Test fun `surfaces http errors`() = runTest {
        val srv = server(500, "boom", mutableListOf())
        try {
            val backend = OpenAiCompatibleBackend("http://127.0.0.1:${srv.address.port}/v1", "m")
            try {
                backend.generate(listOf(ChatMessage(ChatMessage.Role.USER, "x")))
                fail("expected error")
            } catch (e: TranslationException) {
                assertTrue(e.message!!.contains("500"))
            }
        } finally {
            srv.stop(0)
        }
    }

    @Test fun `a bare host gets v1, an address with a path is used as given`() {
        assertEquals("http://pc:11434/v1/chat/completions", chatEndpoint("http://pc:11434"))
        assertEquals("http://pc:1234/v1/chat/completions", chatEndpoint("http://pc:1234/v1/"))
        assertEquals("https://openrouter.ai/api/v1/chat/completions", chatEndpoint("https://openrouter.ai/api"))
        assertEquals(
            "https://generativelanguage.googleapis.com/v1beta/openai/chat/completions",
            chatEndpoint("https://generativelanguage.googleapis.com/v1beta/openai/"),
        )
    }
}

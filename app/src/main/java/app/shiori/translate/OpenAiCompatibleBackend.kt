package app.shiori.translate

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.net.HttpURLConnection
import java.net.URI

/**
 * Talks to any `/v1/chat/completions` server: llama.cpp `llama-server`,
 * LM Studio, Ollama, vLLM, or a hosted API. Pointing it at a model on your own
 * PC or LAN is the "local" option until the on-device MNN backend lands.
 *
 * Uses HttpURLConnection so it runs unchanged on Android and the JVM.
 */
class OpenAiCompatibleBackend(
    baseUrl: String,
    private val model: String,
    private val apiKey: String? = null,
    private val timeoutMs: Int = 60_000,
) : LlmBackend {
    private val endpoint = baseUrl.trimEnd('/').let { if (it.endsWith("/v1")) it else "$it/v1" } + "/chat/completions"
    private val json = Json { ignoreUnknownKeys = true }

    override val isLoaded: Boolean get() = model.isNotBlank()

    override suspend fun generate(
        messages: List<ChatMessage>,
        params: GenerationParams,
        onToken: (String) -> Unit,
    ): String = withContext(Dispatchers.IO) {
        val body = buildJsonObject {
            put("model", model)
            put("temperature", params.temperature)
            put("top_p", params.topP)
            put("max_tokens", params.maxNewTokens)
            put("stream", false)
            putJsonArray("messages") {
                messages.forEach { m ->
                    add(buildJsonObject {
                        put("role", m.role.name.lowercase())
                        put("content", m.content)
                    })
                }
            }
        }.toString()

        val conn = URI(endpoint).toURL().openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "POST"
            conn.connectTimeout = 10_000
            conn.readTimeout = timeoutMs
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            if (!apiKey.isNullOrBlank()) conn.setRequestProperty("Authorization", "Bearer $apiKey")
            conn.outputStream.use { it.write(body.toByteArray()) }

            val code = conn.responseCode
            val text = (if (code in 200..299) conn.inputStream else conn.errorStream)
                ?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) throw TranslationException("Server returned HTTP $code: ${text.take(200)}")

            val content = json.parseToJsonElement(text).jsonObject["choices"]?.jsonArray?.firstOrNull()
                ?.jsonObject?.get("message")?.let { it as? JsonObject }
                ?.get("content")?.jsonPrimitive?.contentOrNull
                ?: throw TranslationException("Unexpected response: ${text.take(200)}")
            onToken(content)
            content
        } finally {
            conn.disconnect()
        }
    }
}

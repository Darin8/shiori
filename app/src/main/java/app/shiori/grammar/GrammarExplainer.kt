package app.shiori.grammar

import android.util.Log
import app.shiori.LOG_TAG
import app.shiori.translate.GenerationParams
import app.shiori.translate.LlmBackend
import app.shiori.translate.TranslationException
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException

/** The chat server to ask, as the user set it up for translation. */
class GrammarServer(val backend: LlmBackend, val model: String, val language: String)

sealed interface GrammarResult {
    data class Explained(val breakdown: GrammarBreakdown, val model: String) : GrammarResult
    /** No server is set up. */
    data object NoServer : GrammarResult
    /** Asking failed; [message] is for the user. */
    data class Failed(val message: String) : GrammarResult
}

/**
 * Explains a sentence's grammar with the user's chat server, and keeps each answer in [cacheDir] (the newest
 * [MAX_CACHED]) so opening a sentence again is instant and costs nothing.
 */
class GrammarExplainer(
    private val cacheDir: File,
    private val server: () -> GrammarServer?,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    /**
     * The breakdown of [sentence], with [before] (the line shown before it) as context. A kept answer is returned unless
     * [fresh] asks for a new one.
     */
    suspend fun explain(sentence: String, before: String?, fresh: Boolean = false): GrammarResult {
        val file = File(cacheDir, key(sentence) + ".json")
        if (!fresh) readCached(file)?.let { return it }
        val s = server() ?: return GrammarResult.NoServer
        return try {
            val reply = s.backend.generate(GrammarPrompt.build(sentence, before, s.language), PARAMS)
            val breakdown = parseBreakdown(reply)
            withContext(io) { write(file, breakdown, s.model) }
            GrammarResult.Explained(breakdown, s.model)
        } catch (e: CancellationException) {
            throw e
        } catch (e: GrammarFormatException) {
            Log.w(LOG_TAG, "grammar reply unreadable: ${e.message}")
            GrammarResult.Failed("The model's answer couldn't be read. Try again.")
        } catch (e: TranslationException) {
            Log.w(LOG_TAG, "grammar request failed: ${e.message}")
            GrammarResult.Failed(serverMessage(e.message.orEmpty()))
        } catch (e: IOException) {
            Log.w(LOG_TAG, "grammar request failed", e)
            GrammarResult.Failed("Couldn't reach the server. Check your connection and try again.")
        } catch (e: SerializationException) {
            Log.w(LOG_TAG, "grammar server sent something other than a chat reply", e)
            GrammarResult.Failed("The server's reply wasn't a chat answer. Check the server address in Settings › Translation.")
        } catch (e: IllegalArgumentException) {
            Log.w(LOG_TAG, "grammar server address unusable", e)
            GrammarResult.Failed("The server address in Settings › Translation isn't valid.")
        }
    }

    private suspend fun readCached(file: File): GrammarResult? = withContext(io) {
        if (!file.isFile) return@withContext null
        try {
            val text = file.readText()
            val model = text.substringBefore('\n')
            GrammarResult.Explained(parseBreakdown(text.substringAfter('\n')), model)
        } catch (e: IOException) {
            Log.w(LOG_TAG, "reading a kept grammar breakdown failed", e)
            null
        } catch (e: GrammarFormatException) {
            file.delete()
            null
        }
    }

    private fun write(file: File, breakdown: GrammarBreakdown, model: String) {
        try {
            cacheDir.mkdirs()
            file.writeText(model + "\n" + breakdown.toJson())
            val kept = cacheDir.listFiles { f -> f.name.endsWith(".json") }.orEmpty()
            if (kept.size > MAX_CACHED) kept.sortedBy { it.lastModified() }.take(kept.size - MAX_CACHED).forEach { it.delete() }
        } catch (e: IOException) {
            Log.w(LOG_TAG, "keeping a grammar breakdown failed", e)
        }
    }

    companion object {
        const val MAX_CACHED = 500

        /** Room for a full breakdown, and for the hidden reasoning that thinking models count against the limit. */
        private val PARAMS = GenerationParams(maxNewTokens = 8192, temperature = 0.3f)

        private fun key(sentence: String): String =
            MessageDigest.getInstance("SHA-256").digest(sentence.trim().toByteArray()).joinToString("") { "%02x".format(it) }.take(32)

        internal fun serverMessage(error: String): String = when {
            "HTTP 429" in error -> "The server is limiting requests (Gemini's free tier allows only so many a minute and a day). Try again later."
            "HTTP 401" in error || "HTTP 403" in error -> "The server refused the API key. Check it in Settings › Translation."
            "HTTP 404" in error -> "The server doesn't know that model. Check the model name in Settings › Translation."
            else -> "The server returned an error. Try again."
        }
    }
}

package app.shiori.translate

import android.content.Context
import android.content.SharedPreferences

/**
 * What the user set up for sentence translation. Stored in the app's main prefs under `translate.*` keys.
 *
 * Translation inside Shiori (under a definition, and in games) needs an OpenAI-compatible server (llama.cpp, LM Studio or
 * Ollama on a PC, or a hosted API). In the reader, the sentence bar's Translate hands the text to the phone's own
 * translator app instead, and does not use these settings.
 */
data class TranslationSettings(
    /** Show the line's translation under the dictionary entry in the popup. */
    val showInPopup: Boolean = true,
    val targetLanguage: String = "en",
    val serverUrl: String = "",
    val serverModel: String = "",
    val serverApiKey: String = "",
) {
    val serverConfigured: Boolean get() = serverUrl.isNotBlank() && serverModel.isNotBlank()

    /** The engines to use: the server when it is set up, otherwise none. */
    fun engines(context: Context): List<Translator> = buildList {
        if (serverConfigured) {
            add(
                LlmTranslator(
                    id = "server",
                    displayName = serverModel,
                    backend = OpenAiCompatibleBackend(serverUrl, serverModel, serverApiKey.ifBlank { null }),
                    languages = TranslationPrompt.supportedLanguages,
                    kind = EngineKind.SERVER,
                ),
            )
        }
    }

    fun save(prefs: SharedPreferences) {
        prefs.edit()
            .putBoolean(K_POPUP, showInPopup)
            .putString(K_TARGET, targetLanguage)
            .putString(K_URL, serverUrl.trim())
            .putString(K_MODEL, serverModel.trim())
            .putString(K_KEY, serverApiKey.trim())
            .apply()
    }

    companion object {
        /** Source language is fixed: Shiori reads Japanese. */
        const val SOURCE_LANGUAGE = "ja"
        const val K_POPUP = "translate.popup"
        const val K_TARGET = "translate.target"
        const val K_URL = "translate.serverUrl"
        const val K_MODEL = "translate.serverModel"
        const val K_KEY = "translate.serverKey"
        val KEYS = setOf(K_POPUP, K_TARGET, K_URL, K_MODEL, K_KEY)

        fun load(prefs: SharedPreferences) = TranslationSettings(
            showInPopup = prefs.getBoolean(K_POPUP, true),
            targetLanguage = prefs.getString(K_TARGET, null) ?: "en",
            serverUrl = prefs.getString(K_URL, null).orEmpty(),
            serverModel = prefs.getString(K_MODEL, null).orEmpty(),
            serverApiKey = prefs.getString(K_KEY, null).orEmpty(),
        )
    }
}

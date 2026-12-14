package app.shiori.translate

import android.content.SharedPreferences

/**
 * What the user set up for sentence translation, stored in the main prefs under `translate.*`. Translation inside
 * Shiori needs an OpenAI-compatible server; the reader's Translate hands text to the phone's own translator instead.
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

    /** The chat server the user set up, or null when there is none. */
    fun chatBackend(timeoutMs: Int = 60_000): LlmBackend? =
        if (serverConfigured) OpenAiCompatibleBackend(serverUrl, serverModel, serverApiKey.ifBlank { null }, timeoutMs) else null

    /** The engines to use: the server when it is set up, otherwise none. */
    fun engines(): List<Translator> = listOfNotNull(
        chatBackend()?.let { LlmTranslator(id = "server", displayName = serverModel, backend = it, languages = TranslationPrompt.supportedLanguages) },
    )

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

package app.shiori

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import app.shiori.anki.AnkiExporter
import app.shiori.book.Library
import app.shiori.capture.CapturedFrame
import app.shiori.dict.Deinflector
import app.shiori.dict.DictionaryDb
import app.shiori.dict.Lookup
import app.shiori.hotkey.HotkeyService
import app.shiori.ocr.defaultOcrEngine
import app.shiori.translate.ContextRing
import app.shiori.translate.LanguagePair
import app.shiori.translate.TranslationRequest
import app.shiori.translate.TranslationResult
import app.shiori.translate.TranslationService
import app.shiori.translate.TranslationSettings

/** App-level singletons shared by the setup screen and the hotkey service. */
class ShioriApp : Application() {
    val dictionaryDb by lazy { DictionaryDb(this) }
    val deinflector by lazy {
        Deinflector(assets.open("japanese-transforms.json").bufferedReader().use { it.readText() })
    }
    val lookup by lazy { Lookup(dictionaryDb, deinflector) }
    val ocr by lazy { defaultOcrEngine(this) }
    val exporter by lazy { AnkiExporter(this) }
    val library by lazy { Library(java.io.File(filesDir, "books")) }

    val prefs: SharedPreferences by lazy { getSharedPreferences(HotkeyService.PREFS, Context.MODE_PRIVATE) }

    @Volatile var translationSettings: TranslationSettings = TranslationSettings()
        private set
    val translation by lazy { TranslationService(translationSettings.engines()) }

    // Held as a field: SharedPreferences keeps listeners weakly.
    private val translationPrefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key in TranslationSettings.KEYS) reloadTranslation()
    }

    /** The latest frame any pass captured (hotkey or live), in memory only; the region editor starts from it. */
    @Volatile var latestFrame: CapturedFrame? = null

    override fun onCreate() {
        super.onCreate()
        translationSettings = TranslationSettings.load(prefs)
        prefs.registerOnSharedPreferenceChangeListener(translationPrefsListener)
    }

    private fun reloadTranslation() {
        translationSettings = TranslationSettings.load(prefs)
        kotlinx.coroutines.runBlocking { translation.setPreferences(translationSettings.engines()) }
    }

    /** Recent translations, sent along as context; cleared when a capture session ends. */
    val contextRing = ContextRing()

    /**
     * Translates one unit of Japanese (a text block from the overlay, a sentence from a reader) into the user's target
     * language, with the recent translations as context, and records the result for the next call. Suspends on
     * network; throws on failure.
     */
    suspend fun translateText(text: String): TranslationResult {
        val source = TranslationSettings.SOURCE_LANGUAGE
        val target = translationSettings.targetLanguage
        val result = translation.translate(
            TranslationRequest(text, LanguagePair(source, target), history = contextRing.recent(source, target, exclude = text.trim())),
        )
        contextRing.push(text.trim(), result.text, source, target)
        return result
    }
}

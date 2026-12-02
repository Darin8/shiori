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
    val translation by lazy { TranslationService(translationSettings.engines(this)) }
    /** Offline translation models: downloads, progress, deletes. */
    val offlineModels by lazy { app.shiori.translate.OfflineModels(this) }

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
        kotlinx.coroutines.runBlocking { translation.setPreferences(translationSettings.engines(this@ShioriApp)) }
    }

    private fun translationPair() = LanguagePair(TranslationSettings.SOURCE_LANGUAGE, translationSettings.targetLanguage)

    /** True when some engine can translate the current language pair now, whatever the popup setting says. */
    suspend fun translationAvailable(): Boolean = translation.available(translationPair()).isNotEmpty()

    /** True when the popup should show a translation: it is turned on and [translationAvailable]. */
    suspend fun canTranslate(): Boolean = translationSettings.showInPopup && translationAvailable()

    /** Recent translations, sent along as context; cleared when a capture session ends. */
    val contextRing = ContextRing()

    /**
     * Translates one unit of Japanese (a text block from the overlay, a sentence from a reader) into the user's target
     * language, with the recent translations as context, and records the result for the next call (unless [record] is
     * false: a reader's free text selection is not a line of the story and must not become context). Suspends on
     * network; throws on failure.
     */
    suspend fun translateText(text: String, record: Boolean = true): TranslationResult {
        val (source, target) = translationPair()
        val result = translation.translate(
            TranslationRequest(text, LanguagePair(source, target), history = contextRing.recent(source, target, exclude = text.trim())),
        )
        if (record) contextRing.push(text.trim(), result.text, source, target)
        return result
    }
}

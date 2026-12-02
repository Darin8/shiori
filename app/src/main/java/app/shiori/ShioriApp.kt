package app.shiori

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import app.shiori.anki.AnkiExporter
import app.shiori.capture.CapturedFrame
import app.shiori.dict.Deinflector
import app.shiori.dict.DictionaryDb
import app.shiori.dict.Lookup
import app.shiori.hotkey.HotkeyService
import app.shiori.ocr.defaultOcrEngine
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

    /** Translates one OCR line (Japanese → the user's target). Suspends on network; throws on failure. */
    suspend fun translateLine(line: String, context: List<String> = emptyList()): TranslationResult =
        translation.translate(
            TranslationRequest(line, LanguagePair(TranslationSettings.SOURCE_LANGUAGE, translationSettings.targetLanguage), context),
        )
}

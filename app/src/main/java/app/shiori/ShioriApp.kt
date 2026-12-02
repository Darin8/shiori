package app.shiori

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import app.shiori.anki.AnkiExporter
import app.shiori.book.Library
import app.shiori.capture.CapturedFrame
import app.shiori.dict.Deinflector
import app.shiori.dict.DictSearch
import app.shiori.dict.GlossIndexer
import app.shiori.dict.DictionaryDb
import app.shiori.dict.DictionaryDownloads
import app.shiori.dict.Lookup
import app.shiori.hotkey.HotkeyService
import app.shiori.ocr.defaultOcrEngine
import app.shiori.translate.ContextRing
import app.shiori.translate.LanguagePair
import app.shiori.translate.ModelCleanup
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
    /** Recommended-dictionary downloads; they outlive the Settings page. */
    val downloads by lazy { DictionaryDownloads(cacheDir, { dictionaryDb }) }
    val dictSearch by lazy { DictSearch(dictionaryDb, deinflector) }
    /** Fills the English search index in the background after the database upgrade; resumes after a kill. */
    val glossIndexer by lazy { GlossIndexer(dictionaryDb) }
    val ocr by lazy { defaultOcrEngine(this) }
    val exporter by lazy { AnkiExporter(this) }
    val library by lazy { Library(java.io.File(filesDir, "books")) }

    val prefs: SharedPreferences by lazy { getSharedPreferences(HotkeyService.PREFS, Context.MODE_PRIVATE) }

    @Volatile var translationSettings: TranslationSettings = TranslationSettings()
        private set
    val translation by lazy { TranslationService(translationSettings.engines(this)) }

    // Held as a field: SharedPreferences keeps listeners weakly.
    private val translationPrefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key in TranslationSettings.KEYS) reloadTranslation()
    }

    /** The latest frame any pass captured (hotkey or live), in memory only; the region editor starts from it. */
    @Volatile var latestFrame: CapturedFrame? = null

    override fun onCreate() {
        super.onCreate()
        // A download or import killed with the app leaves temp files in the cache; nothing is running yet.
        DictionaryDownloads.deleteStaleTempFiles(cacheDir)
        translationSettings = TranslationSettings.load(prefs)
        prefs.registerOnSharedPreferenceChangeListener(translationPrefsListener)
        // The on-device translation models are gone; free the space they took (once, off the main thread).
        Thread {
            val freed = ModelCleanup.deleteDownloadedModels(noBackupFilesDir)
            if (freed > 0) android.util.Log.i("Shiori", "Deleted old translation models, freed ${freed / 1_000_000} MB")
        }.start()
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
     * Translates one unit of Japanese from a game (a text block from the overlay) into the user's target language, with
     * the recent translations as context, and records the result for the next call (unless [record] is false).
     * Suspends on network; throws on failure. The reader uses [translateInBook] instead.
     */
    suspend fun translateText(text: String, record: Boolean = true): TranslationResult {
        val (source, target) = translationPair()
        val result = translation.translate(
            TranslationRequest(text, LanguagePair(source, target), history = contextRing.recent(source, target, exclude = text.trim())),
        )
        if (record) contextRing.push(text.trim(), result.text, source, target)
        return result
    }

    /**
     * Translates a sentence or selection of a book with the book text before it as [context]. Unlike [translateText]
     * it neither reads nor feeds the game ring: the story's own preceding text is the context.
     */
    suspend fun translateInBook(text: String, context: String): TranslationResult {
        val (source, target) = translationPair()
        return translation.translate(bookRequest(text, context, LanguagePair(source, target)))
    }
}

/** The request for a reader: the book's preceding text as context, nothing from the game ring. */
internal fun bookRequest(text: String, context: String, pair: LanguagePair) =
    TranslationRequest(text, pair, history = emptyList(), context = context)

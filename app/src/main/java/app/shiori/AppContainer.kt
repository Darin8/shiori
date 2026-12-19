package app.shiori

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import app.shiori.anki.AnkiExporter
import app.shiori.anki.KANJI_FACTS_ASSET
import app.shiori.anki.KanjiFacts
import app.shiori.anki.KnownWords
import app.shiori.anki.KnownWordsFile
import app.shiori.anki.PrefsKnownWordsSettings
import app.shiori.audio.MediaClipPlayer
import app.shiori.audio.WordAudio
import app.shiori.backlog.Backlog
import app.shiori.book.Library
import app.shiori.book.LibraryRepository
import app.shiori.capture.AacDecoder
import app.shiori.capture.CaptureService
import app.shiori.capture.CapturedFrameHolder
import app.shiori.capture.SileroSpeechDetector
import app.shiori.capture.VoiceClips
import app.shiori.dict.Deinflector
import app.shiori.dict.DictSearch
import app.shiori.dict.DictionaryDb
import app.shiori.dict.KanjiLookup
import app.shiori.dict.DictionaryDownloads
import app.shiori.dict.DictionaryRepository
import app.shiori.dict.GlossIndexer
import app.shiori.dict.Lookup
import app.shiori.ocr.defaultOcrEngine
import app.shiori.overlay.FuriganaReadings
import app.shiori.prefs.AppPrefs
import app.shiori.translate.TranslationController
import app.shiori.translate.TranslationPrompt
import app.shiori.grammar.GrammarExplainer
import app.shiori.grammar.GrammarServer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import java.io.File

/**
 * Builds the app-scoped objects once and hands them to the components that need them (manual dependency injection).
 * Components read it once at their edge ([container]) and pass what they use further down.
 */
class AppContainer(private val app: Application) {
    /** For startup and app-lifetime jobs; never cancelled. */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val prefs: SharedPreferences by lazy { app.getSharedPreferences(AppPrefs.FILE, Context.MODE_PRIVATE) }

    val dictionaryDb by lazy { DictionaryDb(app) }
    val deinflector by lazy {
        Deinflector(app.assets.open("japanese-transforms.json").bufferedReader().use { it.readText() })
    }
    val lookup by lazy { Lookup(dictionaryDb, deinflector) }
    val furigana by lazy { FuriganaReadings(lookup) }
    val dictSearch by lazy { DictSearch(dictionaryDb, deinflector) }
    val kanjiLookup by lazy { KanjiLookup(dictionaryDb) }
    /** Fills the English search index in the background after the database upgrade; resumes after a kill. */
    val glossIndexer by lazy { GlossIndexer(dictionaryDb, scope) }
    /** Recommended-dictionary downloads; they outlive the Settings page. */
    val downloads by lazy { DictionaryDownloads(app.cacheDir, { dictionaryDb }) }

    val ocr by lazy { defaultOcrEngine(app) }
    val wordAudio by lazy { WordAudio(prefs, app.contentResolver, MediaClipPlayer()) }
    val exporter by lazy { AnkiExporter(app, wordAudio, KanjiFacts { app.assets.open(KANJI_FACTS_ASSET) }) }
    val knownWords by lazy {
        KnownWords(KnownWordsFile(File(app.filesDir, "known_words.txt")), exporter, PrefsKnownWordsSettings(prefs), scope)
    }
    val library by lazy { Library(File(app.filesDir, "books")) }
    val libraryRepository by lazy { LibraryRepository(library, scope) }
    val dictionaries by lazy { DictionaryRepository(dictionaryDb) }

    val speechDetector by lazy { SileroSpeechDetector { app.assets.open("silero/silero_vad.onnx").use { it.readBytes() } } }
    val voiceClips by lazy { VoiceClips(speechDetector) }

    val captureFrames = CapturedFrameHolder()
    val backlog by lazy {
        Backlog(
            File(app.filesDir, "backlog"), scope, voiceClips::encodeLine, voiceClips::encodeAll, AacDecoder::decode,
            audio = { CaptureService.instance?.gameAudio?.takeIf { it.recording } },
        )
    }
    val translation by lazy { TranslationController(prefs, scope) }
    val grammar by lazy {
        GrammarExplainer(File(app.filesDir, "grammar"), server = {
            val s = translation.settings
            // A breakdown is several times longer than a translation, and thinking models reason first.
            s.chatBackend(timeoutMs = 120_000)?.let { GrammarServer(it, s.serverModel, TranslationPrompt.languageName(s.targetLanguage)) }
        })
    }
}

/** The container of the app this context belongs to. Read it once at a component's edge, not inside logic. */
val Context.container: AppContainer get() = (applicationContext as ShioriApp).container

package app.shiori.translate

import android.content.SharedPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Owns sentence translation: the user's [settings], the engine list built from them, and the game's [ContextRing].
 * Settings reload when their prefs change; the engines are swapped in a job on [scope], and every translation first
 * waits for the latest swap, so one started after a change always uses the new settings.
 */
class TranslationController(
    private val prefs: SharedPreferences,
    private val scope: CoroutineScope,
    private val buildEngines: (TranslationSettings) -> List<Translator> = { it.engines() },
) {
    @Volatile var settings: TranslationSettings = TranslationSettings.load(prefs)
        private set

    private val service by lazy { TranslationService(buildEngines(settings)) }

    /** Recent translations, sent along as context; cleared when a capture session ends. */
    private val contextRing = ContextRing()

    private var pendingReload: Job? = null

    // Held as a field: SharedPreferences keeps listeners weakly.
    private val prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key in TranslationSettings.KEYS) reload()
    }

    init {
        prefs.registerOnSharedPreferenceChangeListener(prefsListener)
    }

    private fun reload() {
        val loaded = TranslationSettings.load(prefs)
        settings = loaded
        synchronized(this) {
            val previous = pendingReload
            pendingReload = scope.launch {
                previous?.join()
                service.setPreferences(buildEngines(loaded))
            }
        }
    }

    private suspend fun awaitReload() {
        val job = synchronized(this) { pendingReload }
        job?.join()
    }

    private fun pair() = LanguagePair(TranslationSettings.SOURCE_LANGUAGE, settings.targetLanguage)

    /** True when some engine can translate the current language pair now, whatever the popup setting says. */
    suspend fun translationAvailable(): Boolean {
        awaitReload()
        return service.available(pair()).isNotEmpty()
    }

    /** True when the popup should show a translation: it is turned on and [translationAvailable]. */
    suspend fun canTranslate(): Boolean = settings.showInPopup && translationAvailable()

    /** Forgets the recent game translations; a play session ended. */
    fun clearContext() = contextRing.clear()

    /**
     * Translates one unit of Japanese from a game (a text block from the overlay) into the user's target language, with
     * the recent translations as context, and records the result for the next call (unless [record] is false).
     * Suspends on network; throws on failure. The reader uses [translateInBook] instead.
     */
    suspend fun translateText(text: String, record: Boolean = true): TranslationResult {
        awaitReload()
        val (source, target) = pair()
        val result = service.translate(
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
        awaitReload()
        return service.translate(bookRequest(text, context, pair()))
    }
}

/** The request for a reader: the book's preceding text as context, nothing from the game ring. */
internal fun bookRequest(text: String, context: String, pair: LanguagePair) =
    TranslationRequest(text, pair, history = emptyList(), context = context)

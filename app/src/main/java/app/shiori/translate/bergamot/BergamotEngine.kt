package app.shiori.translate.bergamot

import android.content.Context
import android.os.Build
import app.shiori.translate.EngineKind
import app.shiori.translate.LanguagePair
import app.shiori.translate.TranslationException
import app.shiori.translate.TranslationRequest
import app.shiori.translate.Translator
import java.io.File

/**
 * Firefox Translations on the phone, as a [Translator]. Offline and fast, but literal and without context (history,
 * context and glossary are ignored; a sentence NMT model can't take background text). Only offered for a pair once every model it needs is downloaded.
 */
class BergamotEngine(
    private val manager: BergamotModelManager,
    private val engine: suspend () -> BergamotTranslator,
) : Translator {
    override val id = ID
    override val displayName = "Firefox Translations"
    override val kind = EngineKind.LOCAL_NMT

    override fun isAvailable() = runsNatively()

    override fun supports(pair: LanguagePair) = manager.isInstalled(pair.source, pair.target)

    override suspend fun translate(request: TranslationRequest): String {
        val dirs = manager.requiredDirections(request.pair.source, request.pair.target)
            ?: throw TranslationException("Firefox Translations has no model for ${request.pair}")
        val files = dirs.map { manager.filesFor(it) ?: throw TranslationException("Model $it is not downloaded") }
        val t = engine()
        return when (files.size) {
            1 -> t.translateSingle(files[0], request.text)
            else -> t.translatePivot(files[0], files[1], request.text)
        }
    }

    companion object {
        const val ID = "bergamot"

        /**
         * The native library is arm64-v8a only, and must run natively. On x86 hosts (emulators, Chromebooks, PC
         * players) ARM code runs through a binary translator; Google's x86_64 emulator image crashed (SIGSEGV, which
         * takes the whole app down) on the first translation there, so those hosts don't get the on-phone engine.
         */
        fun runsNatively() = Build.SUPPORTED_ABIS.firstOrNull() == "arm64-v8a"

        fun modelsRoot(context: Context) = File(context.noBackupFilesDir, "models")

        fun create(context: Context): BergamotEngine {
            val app = context.applicationContext
            return BergamotEngine(BergamotModelManager(modelsRoot(app), BergamotCatalog.load(app))) {
                BergamotTranslator.getInstance(app)
            }
        }
    }
}

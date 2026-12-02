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
 * Firefox Translations on the phone, as a [Translator]. Offline and fast, but literal and without context (history
 * and glossary are ignored). Only offered for a pair once every model it needs is downloaded.
 */
class BergamotEngine(
    private val manager: BergamotModelManager,
    private val engine: suspend () -> BergamotTranslator,
) : Translator {
    override val id = ID
    override val displayName = "Firefox Translations"
    override val kind = EngineKind.LOCAL_NMT

    /** The native library is built for arm64-v8a only. */
    override fun isAvailable() = Build.SUPPORTED_ABIS.contains("arm64-v8a")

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

        fun modelsRoot(context: Context) = File(context.noBackupFilesDir, "models")

        fun create(context: Context): BergamotEngine {
            val app = context.applicationContext
            return BergamotEngine(BergamotModelManager(modelsRoot(app), BergamotCatalog.load(app))) {
                BergamotTranslator.getInstance(app)
            }
        }
    }
}

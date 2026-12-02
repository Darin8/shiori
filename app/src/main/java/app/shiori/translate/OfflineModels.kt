package app.shiori.translate

import android.content.Context
import app.shiori.translate.bergamot.BergamotCatalog
import app.shiori.translate.bergamot.BergamotEngine
import app.shiori.translate.bergamot.BergamotModelManager
import app.shiori.translate.bergamot.BergamotTranslator
import app.shiori.translate.mnn.GemmaE2BEngine
import app.shiori.translate.mnn.HyMt2Engine
import app.shiori.translate.mnn.MnnTranslator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * App-wide state of the offline translation models: which are on the phone, which are downloading and how far.
 * Lives in ShioriApp so a download keeps going when the settings dialog closes.
 *
 * Keys are Firefox Translations directions ("ja-en", "en-de") plus [GemmaE2BEngine.KEY] and [HyMt2Engine.KEY] for the on-device LLMs.
 */
class OfflineModels(context: Context) {
    private val app = context.applicationContext
    val catalog = BergamotCatalog.load(app)
    val manager = BergamotModelManager(BergamotEngine.modelsRoot(app), catalog)
    private val packs: Map<String, ModelPack> =
        catalog.directions.keys.associateWith { manager.pack(it)!! } +
            (GemmaE2BEngine.KEY to GemmaE2BEngine.pack(app)) + (HyMt2Engine.KEY to HyMt2Engine.pack(app))
    private val downloader = ModelDownloader()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val jobs = HashMap<String, Job>()

    sealed interface State {
        data object NotInstalled : State
        data class Downloading(val done: Long, val total: Long) : State {
            val fraction: Float get() = if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else 0f
        }
        data object Installed : State
        data class Failed(val message: String) : State
    }

    private val _states = MutableStateFlow(packs.mapValues { (_, p) -> initial(p) })
    val states: StateFlow<Map<String, State>> = _states

    private fun initial(p: ModelPack) = if (p.isInstalled()) State.Installed else State.NotInstalled

    private fun set(key: String, s: State) = _states.update { it + (key to s) }

    /** Size in bytes on the phone. */
    fun size(key: String): Long = packs[key]?.size ?: 0L

    /** The Firefox Translations directions Japanese → [target] needs (one, or two through English). */
    fun directionsFor(target: String): List<String> = manager.requiredDirections(SOURCE, target).orEmpty()

    /** False on devices that can't run Firefox Translations (see [BergamotEngine.runsNatively]). */
    val supported: Boolean get() = BergamotEngine.runsNatively()

    /** False where Hy-MT2 can't run: not ARM, or less than [HyMt2Engine.TOTAL_RAM_FLOOR] of RAM. */
    val llmSupported: Boolean get() = HyMt2Engine.deviceOk(app)

    /** False where Gemma 4 E2B can't run: not ARM, or less than [GemmaE2BEngine.TOTAL_RAM_FLOOR] of RAM. */
    val gemmaSupported: Boolean get() = GemmaE2BEngine.deviceOk(app)

    val totalRam: Long get() = HyMt2Engine.totalRam(app)

    fun download(key: String) {
        val pack = packs[key] ?: return
        synchronized(jobs) {
            if (jobs[key]?.isActive == true) return
            set(key, State.Downloading(0, pack.size))
            jobs[key] = scope.launch {
                val out = downloader.install(pack) { p -> set(key, State.Downloading(p.done, p.total)) }
                set(key, when (out) {
                    ModelDownloader.Outcome.Success -> State.Installed
                    ModelDownloader.Outcome.Cancelled -> State.NotInstalled
                    is ModelDownloader.Outcome.NotEnoughSpace -> State.Failed("Not enough space (needs ${size(out.neededBytes)})")
                    is ModelDownloader.Outcome.Failed -> State.Failed("Download failed. Check your connection and try again.")
                })
            }
        }
    }

    fun cancel(key: String) {
        val job = synchronized(jobs) { jobs.remove(key) }
        job?.cancel()
        set(key, State.NotInstalled)
        // Wait for the download loop to stop writing before removing its files.
        scope.launch { job?.join(); packs[key]?.tmpDir?.deleteRecursively() }
    }

    fun delete(key: String) {
        val pack = packs[key] ?: return
        scope.launch {
            // Release the loaded model first: an mmap'd file frees no disk while it is mapped.
            if (key == HyMt2Engine.KEY || key == GemmaE2BEngine.KEY) MnnTranslator.getInstance(app).unloadIfLoaded(pack.dir.absolutePath)
            else BergamotTranslator.getInstance(app).evictDirection(key)
            pack.delete()
            set(key, initial(pack))
        }
    }

    companion object {
        const val SOURCE = "ja"

        /** "55 MB", "1.0 GB". */
        fun size(bytes: Long): String =
            if (bytes >= 1_000_000_000) "%.1f GB".format(java.util.Locale.US, bytes / 1e9) else "${(bytes + 500_000) / 1_000_000} MB"
    }
}

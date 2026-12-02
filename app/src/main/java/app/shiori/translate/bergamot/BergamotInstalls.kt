package app.shiori.translate.bergamot

import android.content.Context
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
 */
class BergamotInstalls(context: Context) {
    private val app = context.applicationContext
    val catalog = BergamotCatalog.load(app)
    val manager = BergamotModelManager(BergamotEngine.modelsRoot(app), catalog)
    private val downloader = BergamotDownloader(manager, catalog)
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

    private val _states = MutableStateFlow(catalog.directions.keys.associateWith { initial(it) })
    val states: StateFlow<Map<String, State>> = _states

    private fun initial(direction: String) =
        if (manager.isDirectionInstalled(direction)) State.Installed else State.NotInstalled

    private fun set(direction: String, s: State) = _states.update { it + (direction to s) }

    /** Download size in bytes (uncompressed, as stored on the phone). */
    fun size(direction: String): Long = catalog.directions[direction]?.size ?: 0L

    /** The directions Japanese → [target] needs (one, or two through English). Empty if unsupported. */
    fun directionsFor(target: String): List<String> =
        manager.requiredDirections(SOURCE, target).orEmpty()

    /** False on devices that can't run the engine (see [BergamotEngine.runsNatively]). */
    val supported: Boolean get() = BergamotEngine.runsNatively()

    fun isReady(target: String): Boolean = supported && manager.isInstalled(SOURCE, target)

    fun download(direction: String) {
        synchronized(jobs) {
            if (jobs[direction]?.isActive == true) return
            set(direction, State.Downloading(0, size(direction)))
            jobs[direction] = scope.launch {
                val out = downloader.install(direction) { p -> set(direction, State.Downloading(p.done, p.total)) }
                set(direction, when (out) {
                    BergamotDownloader.Outcome.Success -> State.Installed
                    BergamotDownloader.Outcome.Cancelled -> State.NotInstalled
                    is BergamotDownloader.Outcome.NotEnoughSpace -> State.Failed("Not enough space (needs ${mb(out.neededBytes)})")
                    is BergamotDownloader.Outcome.Failed -> State.Failed("Download failed. Check your connection and try again.")
                })
            }
        }
    }

    fun cancel(direction: String) {
        val job = synchronized(jobs) { jobs.remove(direction) }
        job?.cancel()
        set(direction, State.NotInstalled)
        // Wait for the download loop to stop writing before removing its files.
        scope.launch { job?.join(); downloader.discardPartial(direction) }
    }

    fun delete(direction: String) {
        scope.launch {
            BergamotTranslator.getInstance(app).evictDirection(direction)
            manager.deleteDirection(direction)
            set(direction, initial(direction))
        }
    }

    companion object {
        const val SOURCE = "ja"
        fun mb(bytes: Long) = "${(bytes + 500_000) / 1_000_000} MB"
    }
}

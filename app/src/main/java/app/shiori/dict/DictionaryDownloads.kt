package app.shiori.dict

import app.shiori.LOG_TAG
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** What one recommended dictionary's download is doing. A dictionary with no entry is idle. */
sealed interface DownloadState {
    val dictionary: RecommendedDictionary
    data class Queued(override val dictionary: RecommendedDictionary) : DownloadState
    /** [total] is -1 when the server sent no length. */
    data class Downloading(override val dictionary: RecommendedDictionary, val done: Long, val total: Long) : DownloadState
    data class Importing(override val dictionary: RecommendedDictionary) : DownloadState
    data class Failed(override val dictionary: RecommendedDictionary, val message: String) : DownloadState
    data class Done(override val dictionary: RecommendedDictionary, val title: String) : DownloadState
}

/** True while the item is waiting for or using the network or the importer. */
val DownloadState.active: Boolean
    get() = this is DownloadState.Queued || this is DownloadState.Downloading || this is DownloadState.Importing

/** The dictionaries in [notInstalled] that "Add all" should queue: those not already queued or running, in list order. */
fun addAllCandidates(notInstalled: List<RecommendedDictionary>, states: Map<String, DownloadState>): List<RecommendedDictionary> =
    notInstalled.filter { states[it.identity]?.active != true }

/**
 * Runs recommended-dictionary downloads outside any screen, so leaving Settings does not cancel one; only [cancel]
 * does. Items run in the order they were started: one download at a time, and one import at a time, with the next
 * download overlapping the current import. An item that has downloaded waits for the importer while still holding the
 * download slot, so at most one finished file waits on disk. Every finished import bumps [imports], which the app
 * observes to reload its dictionary state.
 */
class DictionaryDownloads(
    private val cacheDir: File,
    private val db: () -> DictionaryDb,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val importFile: suspend (File) -> String = { importDownloaded(it, db()) },
) {
    private val _states = MutableStateFlow<Map<String, DownloadState>>(emptyMap())
    /** Each dictionary's state by [RecommendedDictionary.identity]. Done and Failed stay until that dictionary is started again. */
    val states: StateFlow<Map<String, DownloadState>> = _states

    private val _imports = MutableStateFlow(0)
    /** Count of completed imports; changes whenever the installed dictionaries changed. */
    val imports: StateFlow<Int> = _imports

    // Mutex waiters are served in arrival order, which keeps the tap order.
    private val downloadSlot = Mutex()
    private val importSlot = Mutex()
    private val jobs = HashMap<String, Job>()

    private fun set(state: DownloadState) = _states.update { it + (state.dictionary.identity to state) }

    /** Queues [r] unless it is already queued or running. */
    @Synchronized fun start(r: RecommendedDictionary) {
        if (_states.value[r.identity]?.active == true) return
        set(DownloadState.Queued(r))
        // Undispatched, so the item reaches its place in the queue before the next start() call.
        jobs[r.identity] = scope.launch(start = CoroutineStart.UNDISPATCHED) { run(r) }
    }

    /** Queues each of [list] in order. */
    @Synchronized fun startAll(list: List<RecommendedDictionary>) = list.forEach(::start)

    private suspend fun run(r: RecommendedDictionary) {
        try {
            val title = downloadSlot.withLock { downloadAndTakeImportSlot(r) }.let { file -> importHoldingSlot(r, file) }
            set(DownloadState.Done(r, title))
            _imports.update { it + 1 }
        } catch (e: CancellationException) {
            _states.update { it - r.identity }
            throw e
        } catch (e: Exception) {
            android.util.Log.e(LOG_TAG, "recommended dictionary failed", e)
            set(
                DownloadState.Failed(
                    r, (e as? DictionaryDownloadException)?.message ?: "Couldn't add ${r.title}: ${e.message ?: e.javaClass.simpleName}.",
                ),
            )
        } finally {
            val self = currentCoroutineContext()[Job]
            synchronized(this) { jobs.remove(r.identity, self) }
        }
    }

    /** Downloads [r], then waits for the importer and returns holding its slot, so the next download starts only once this import has. */
    private suspend fun downloadAndTakeImportSlot(r: RecommendedDictionary): File {
        set(DownloadState.Downloading(r, 0, -1))
        yield() // an undispatched start must not carry on to the network on the caller's thread
        val file = downloadToCache(r.url, cacheDir) { done, total -> set(DownloadState.Downloading(r, done, total)) }
        try {
            importSlot.lock()
        } catch (e: CancellationException) {
            file.delete()
            throw e
        }
        return file
    }

    private suspend fun importHoldingSlot(r: RecommendedDictionary, file: File): String =
        try {
            set(DownloadState.Importing(r))
            importFile(file)
        } finally {
            importSlot.unlock()
        }

    /** Removes [r] from the queue or cancels its download; an import already under way finishes. */
    @Synchronized fun cancel(r: RecommendedDictionary) {
        val state = _states.value[r.identity]
        if (state is DownloadState.Queued || state is DownloadState.Downloading) jobs[r.identity]?.cancel()
    }

    companion object {
        /** Deletes temp files an earlier run left behind (killed mid-download or mid-import). Call before any download. */
        fun deleteStaleTempFiles(cacheDir: File) {
            cacheDir.listFiles()?.filter { it.name.startsWith("dict-download") || it.name.startsWith("yomitan") }?.forEach { it.delete() }
        }
    }
}

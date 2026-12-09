package app.shiori.dict

import app.shiori.LOG_TAG
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** What the one recommended-dictionary download is doing. */
sealed interface DownloadState {
    data object Idle : DownloadState
    /** [total] is -1 when the server sent no length. */
    data class Downloading(val dictionary: RecommendedDictionary, val done: Long, val total: Long) : DownloadState
    data class Importing(val dictionary: RecommendedDictionary) : DownloadState
    data class Failed(val dictionary: RecommendedDictionary, val message: String) : DownloadState
    data class Done(val dictionary: RecommendedDictionary, val title: String) : DownloadState
}

/**
 * Runs recommended-dictionary downloads outside any screen, so leaving Settings does not cancel one; only [cancel]
 * does. One at a time. Every finished import bumps [imports], which the app observes to reload its dictionary state.
 */
class DictionaryDownloads(
    private val cacheDir: File,
    private val db: () -> DictionaryDb,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {
    private val _state = MutableStateFlow<DownloadState>(DownloadState.Idle)
    val state: StateFlow<DownloadState> = _state

    private val _imports = MutableStateFlow(0)
    /** Count of completed imports; changes whenever the installed dictionaries changed. */
    val imports: StateFlow<Int> = _imports

    private var job: Job? = null

    private fun busy() = _state.value.let { it is DownloadState.Downloading || it is DownloadState.Importing }

    /** Starts downloading [r] unless one is already running. */
    @Synchronized fun start(r: RecommendedDictionary) {
        if (busy()) return
        _state.value = DownloadState.Downloading(r, 0, -1)
        job = scope.launch {
            try {
                val title = downloadAndImport(
                    r, cacheDir, db,
                    { done, total -> _state.value = DownloadState.Downloading(r, done, total) },
                    { _state.value = DownloadState.Importing(r) },
                )
                _state.value = DownloadState.Done(r, title)
                _imports.value++
            } catch (e: CancellationException) {
                _state.value = DownloadState.Idle
                throw e
            } catch (e: Exception) {
                android.util.Log.e(LOG_TAG, "recommended dictionary failed", e)
                _state.value = DownloadState.Failed(
                    r, (e as? DictionaryDownloadException)?.message ?: "Couldn't add ${r.title}: ${e.message ?: e.javaClass.simpleName}.",
                )
            }
        }
    }

    /** Cancels a running download (not an import already under way, which finishes). */
    @Synchronized fun cancel() {
        if (_state.value is DownloadState.Downloading) job?.cancel()
    }

    companion object {
        /** Deletes temp files an earlier run left behind (killed mid-download or mid-import). Call before any download. */
        fun deleteStaleTempFiles(cacheDir: File) {
            cacheDir.listFiles()?.filter { it.name.startsWith("dict-download") || it.name.startsWith("yomitan") }?.forEach { it.delete() }
        }
    }
}

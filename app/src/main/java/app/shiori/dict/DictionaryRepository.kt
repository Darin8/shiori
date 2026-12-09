package app.shiori.dict

import app.shiori.LOG_TAG
import android.util.Log
import java.io.InputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** What the repository needs from the dictionary database; [DictionaryDb] is the real one. */
interface DictionaryStore {
    fun dictionaryInfos(): List<DictInfo>
    fun setEnabled(title: String, enabled: Boolean)
    fun move(title: String, delta: Int)
    fun delete(title: String)
    fun import(zip: InputStream): String
}

/** The dictionary list after an action, and [error] (a message for the user) when the action failed. */
data class DictionaryChange(val infos: List<DictInfo>, val error: String? = null)

/**
 * The imported dictionaries: list, enable, order, delete and import. All of it runs on [dispatcher], so callers may
 * call from the main thread. Every change returns the list as it is afterwards, with a message when it failed.
 */
class DictionaryRepository(
    private val store: DictionaryStore,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    suspend fun list(): List<DictInfo> = withContext(dispatcher) { store.dictionaryInfos() }

    suspend fun setEnabled(title: String, enabled: Boolean) =
        change("Couldn't change “$title”") { store.setEnabled(title, enabled) }

    suspend fun move(title: String, delta: Int) = change("Couldn't move “$title”") { store.move(title, delta) }

    suspend fun delete(title: String) = change("Couldn't delete “$title”") { store.delete(title) }

    /** Imports the Yomitan zip that [open] returns (null: the file couldn't be opened). */
    suspend fun import(open: () -> InputStream?) = change("Couldn't import that file") {
        val input = open() ?: throw java.io.FileNotFoundException("cannot open the file")
        store.import(input)
    }

    private suspend fun change(failure: String, work: () -> Unit): DictionaryChange = withContext(dispatcher) {
        var error: String? = null
        try {
            work()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(LOG_TAG, "dictionary action failed", e)
            error = failure + (e.message?.let { ": $it" } ?: "")
        }
        DictionaryChange(store.dictionaryInfos(), error)
    }
}

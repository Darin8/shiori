package app.shiori.book

import app.shiori.LOG_TAG
import android.util.Log
import java.io.InputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Outcome of an import or delete: a message the screen shows, and whether it worked. */
data class LibraryResult(val message: String, val ok: Boolean)

/**
 * The shelf for the screens: [Library]'s blocking file work behind main-safe functions, with failures turned into
 * messages. [scope] is for work that must finish even when the screen is gone (the app scope).
 */
class LibraryRepository(
    private val library: Library,
    private val scope: CoroutineScope,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    /** Where the cover image of [id] is (it may not exist). */
    fun cover(id: String) = library.cover(id)

    suspend fun books(): List<BookRecord> = withContext(dispatcher) { library.books() }

    /** Imports the EPUB that [open] returns (null: the file couldn't be opened). */
    suspend fun import(open: () -> InputStream?): LibraryResult = withContext(dispatcher) {
        try {
            val input = open() ?: return@withContext LibraryResult("Couldn't open that file", false)
            LibraryResult("Added “${library.import(input).title}”", true)
        } catch (e: CancellationException) {
            throw e
        } catch (e: EpubException) {
            Log.w(LOG_TAG, "import rejected", e)
            LibraryResult("Not a readable EPUB (${e.message})", false)
        } catch (e: Exception) {
            Log.e(LOG_TAG, "import failed", e)
            LibraryResult("Import failed: ${e.message}", false)
        }
    }

    /** Deletes one book; false (and logged) when the files couldn't be removed. */
    suspend fun delete(id: String): Boolean = withContext(dispatcher) {
        try {
            library.delete(id)
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(LOG_TAG, "delete failed", e)
            false
        }
    }

    /** Deletes [ids] in the app scope, so it completes after the screen is gone. */
    fun deleteInBackground(ids: List<String>) {
        scope.launch { ids.forEach { delete(it) } }
    }
}

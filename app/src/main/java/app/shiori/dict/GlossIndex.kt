package app.shiori.dict

import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteStatement
import app.shiori.LOG_TAG
import app.shiori.overlay.glossaryDefinitionLines
import android.util.Log
import java.io.Closeable
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

/**
 * Adds rows to the English full-text table `gloss_fts` (docid = terms.rowid, one text per row: its definition lines
 * separated by newlines). Rows of alternative spellings ("forms") and rows without Latin text are left out.
 */
internal class GlossIndexWriter(sqlite: SQLiteDatabase) : Closeable {
    private val st: SQLiteStatement = sqlite.compileStatement("INSERT OR REPLACE INTO gloss_fts(docid, gloss) VALUES(?,?)")

    fun add(rowId: Long, defTags: String, glossary: JsonElement) {
        if (rowId <= 0 || defTags.split(' ').contains("forms")) return
        val lines = glossaryDefinitionLines(glossary).filter { l -> l.any { it in 'a'..'z' || it in 'A'..'Z' } }
        if (lines.isEmpty()) return
        st.clearBindings()
        st.bindLong(1, rowId)
        st.bindString(2, lines.joinToString("\n"))
        st.executeInsert()
    }

    override fun close() = st.close()
}

/**
 * Fills the full-text table for the rows that existed when the database was upgraded. The work is resumable (progress
 * is stored in `gloss_backfill` in the same transactions as the index rows) and done once: when the row is gone the
 * index is complete. [percent] is -1 until checked, 0..99 while building and 100 when ready. [start] runs the build in
 * [scope] (the app scope: it outlives screens) on [dispatcher], by default one low-priority thread of its own.
 */
class GlossIndexer(
    private val dictionaryDb: DictionaryDb,
    private val scope: CoroutineScope,
    private val dispatcher: CoroutineDispatcher = lowPriorityDispatcher(),
) {
    private val _percent = MutableStateFlow(-1)
    val percent: StateFlow<Int> get() = _percent
    @Volatile private var running = false

    /** Seconds the last full build took, for logging. */
    @Volatile var lastBuildMillis = 0L
        private set

    private fun state(sqlite: SQLiteDatabase): Pair<Long, Long>? =
        sqlite.rawQuery("SELECT next_rowid, last_rowid FROM gloss_backfill WHERE id = 1", null).use { c ->
            if (c.moveToFirst()) c.getLong(0) to c.getLong(1) else null
        }

    /** Starts the build in the background unless it is running or already done. */
    fun start() {
        synchronized(this) {
            if (running) return
            running = true
        }
        scope.launch(dispatcher) {
            try {
                buildMissing()
            } catch (e: CancellationException) {
                throw e // resumable: the stored progress picks up where it stopped
            } catch (e: Exception) {
                Log.e(LOG_TAG, "gloss index failed", e)
            } finally {
                running = false
            }
        }
    }

    /** Builds the missing part of the index, one small transaction at a time; stops promptly when cancelled. */
    suspend fun buildMissing(batch: Int = BATCH) {
        val sqlite = dictionaryDb.db
        val first = state(sqlite)
        if (first == null) { _percent.value = 100; return }
        val t0 = System.nanoTime()
        _percent.value = percentOf(first.first, first.second)
        while (true) {
            val (next, last) = state(sqlite) ?: break
            var maxSeen = next
            var count = 0
            sqlite.beginTransaction()
            try {
                GlossIndexWriter(sqlite).use { writer ->
                    sqlite.rawQuery(
                        "SELECT rowid, def_tags, glossary FROM terms WHERE rowid > ? AND rowid <= ? ORDER BY rowid LIMIT ?",
                        arrayOf(next.toString(), last.toString(), batch.toString()),
                    ).use { c ->
                        while (c.moveToNext()) {
                            maxSeen = c.getLong(0)
                            count++
                            val tags = c.getString(1)
                            if (tags.split(' ').contains("forms")) continue
                            val glossary = try { Json.parseToJsonElement(c.getString(2)) } catch (e: Exception) { continue }
                            writer.add(maxSeen, tags, glossary)
                        }
                    }
                }
                val done = count < batch || maxSeen >= last
                if (done) sqlite.execSQL("DELETE FROM gloss_backfill WHERE id = 1")
                else sqlite.execSQL("UPDATE gloss_backfill SET next_rowid = ? WHERE id = 1", arrayOf<Any>(maxSeen))
                sqlite.setTransactionSuccessful()
            } finally {
                sqlite.endTransaction()
            }
            _percent.value = percentOf(maxSeen, last).coerceAtMost(99)
            delay(2) // let queries from the UI in between batches
        }
        lastBuildMillis = (System.nanoTime() - t0) / 1_000_000
        Log.i(LOG_TAG, "gloss index built in $lastBuildMillis ms")
        _percent.value = 100
    }

    private fun percentOf(done: Long, total: Long) = if (total <= 0) 100 else (done * 100 / total).toInt()

    private companion object { const val BATCH = 500 } // small transactions: lookups wait at most one batch
}

/** One daemon thread at minimum priority that gives itself up when idle, so the index never competes with the UI. */
private fun lowPriorityDispatcher(): CoroutineDispatcher =
    ThreadPoolExecutor(1, 1, 10, TimeUnit.SECONDS, LinkedBlockingQueue()) { r ->
        Thread(r, "gloss-index").apply { priority = Thread.MIN_PRIORITY; isDaemon = true }
    }.apply { allowCoreThreadTimeOut(true) }.asCoroutineDispatcher()

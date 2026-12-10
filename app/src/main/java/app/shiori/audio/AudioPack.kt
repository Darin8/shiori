package app.shiori.audio

import android.content.ContentResolver
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.os.ParcelFileDescriptor
import app.shiori.dict.toHiragana
import app.shiori.dict.toKatakana
import app.shiori.layout.isKanaChar
import java.io.Closeable
import java.io.IOException

/** One recording of a word: [source] is the audio source's id (nhk16, jpod, …), [file] its name inside the pack. */
data class AudioClip(val source: String, val file: String)

/** Yomitan's default order for the local audio server; sources not listed come after these. */
val SOURCE_PRIORITY = listOf("nhk16", "shinmeikai8", "jpod", "jpod_alternate", "forvo")

/** The clip from the best-ranked source; among equals the first one listed. */
fun chooseClip(clips: List<AudioClip>): AudioClip? =
    clips.withIndex().minWithOrNull(compareBy({ rank(it.value.source) }, { it.index }))?.value

private fun rank(source: String): Int = SOURCE_PRIORITY.indexOf(source).let { if (it < 0) SOURCE_PRIORITY.size else it }

/** The word-audio collection of the local-audio-yomichan project, `android.db`. */
interface AudioPack : Closeable {
    /** Clips whose headword is [expression] and whose reading is [reading] or unrecorded, any order. */
    fun clipsFor(expression: String, reading: String): List<AudioClip>

    /** Clips of any headword read [reading]. */
    fun clipsReadAs(reading: String): List<AudioClip>

    fun read(clip: AudioClip): ByteArray?
}

/**
 * Best clip for a word: a match on headword and reading, else, for a word written in kana only, any clip with that
 * reading. A kanji word never falls back to its reading: homophones differ in pitch (箸 and 橋 are both はし).
 */
fun findClip(pack: AudioPack, expression: String, reading: String): AudioClip? =
    chooseClip(pack.clipsFor(expression, reading))
        ?: if (expression.all { isKanaChar(it) }) chooseClip(pack.clipsReadAs(reading)) else null

/**
 * Reads the pack in place through the file descriptor the system picker granted, so a multi-gigabyte file is never copied.
 * Schema (local-audio-yomichan plugin/db_utils.py): `entries(id, expression, reading, source, speaker, display, file)` and
 * `android(id, file, source, data BLOB)`, one `android` row per distinct (file, source).
 */
class SqliteAudioPack private constructor(
    private val db: SQLiteDatabase,
    private val descriptor: ParcelFileDescriptor,
) : AudioPack {
    override fun clipsFor(expression: String, reading: String): List<AudioClip> =
        query(
            "SELECT source, file FROM entries WHERE expression = ? AND (reading IS NULL OR reading IN (?, ?))",
            expression, toHiragana(reading), toKatakana(reading),
        )

    override fun clipsReadAs(reading: String): List<AudioClip> =
        query("SELECT source, file FROM entries WHERE reading IN (?, ?)", toHiragana(reading), toKatakana(reading))

    override fun read(clip: AudioClip): ByteArray? =
        db.rawQuery("SELECT data FROM android WHERE file = ? AND source = ? LIMIT 1", arrayOf(clip.file, clip.source)).use { c ->
            if (c.moveToFirst()) c.getBlob(0) else null
        }

    private fun query(sql: String, vararg args: String): List<AudioClip> =
        db.rawQuery(sql, arrayOf(*args)).use { c ->
            buildList { while (c.moveToNext()) add(AudioClip(c.getString(0), c.getString(1))) }
        }

    override fun close() {
        db.close()
        descriptor.close()
    }

    companion object {
        /** Opens the pack behind [uri] read-only. Throws [IOException] when it can't be read or isn't a local audio database. */
        fun open(resolver: ContentResolver, uri: Uri): SqliteAudioPack {
            val descriptor = try {
                resolver.openFileDescriptor(uri, "r")
            } catch (e: SecurityException) {
                throw IOException("access to the file was lost", e)
            } ?: throw IOException("cannot open the file")
            try {
                // The descriptor stays open as long as the database; the path is only valid while it is.
                val db = SQLiteDatabase.openDatabase(
                    "/proc/self/fd/${descriptor.fd}", null,
                    SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS,
                )
                val tables = db.rawQuery("SELECT name FROM sqlite_master WHERE type = 'table' AND name IN ('entries', 'android')", null)
                    .use { c -> c.count }
                if (tables < 2) {
                    db.close()
                    throw IOException("not a local audio pack (android.db)")
                }
                return SqliteAudioPack(db, descriptor)
            } catch (e: android.database.sqlite.SQLiteException) {
                descriptor.close()
                throw IOException("cannot read the file as a database: ${e.message}", e)
            } catch (e: IOException) {
                descriptor.close()
                throw e
            }
        }
    }
}


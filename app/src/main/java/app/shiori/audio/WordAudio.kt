package app.shiori.audio

import android.content.ContentResolver
import android.content.Intent
import android.content.SharedPreferences
import android.database.sqlite.SQLiteException
import android.media.AudioAttributes
import android.media.MediaDataSource
import android.media.MediaPlayer
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import app.shiori.LOG_TAG
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext

/** Whether a local audio pack is set. */
sealed interface PackState {
    data object Unset : PackState
    data class Ready(val name: String) : PackState
    /** The chosen file can't be read any more (moved, deleted, access revoked); [name] is kept so the row can show it. */
    data class Unreadable(val name: String, val message: String) : PackState
}

/** Plays one clip at a time. Called on the main thread. */
interface ClipPlayer {
    fun play(bytes: ByteArray): Boolean
    fun stop()
}

/**
 * The word-audio pack the user picked: remembers it, opens it on first use, finds and plays the best clip for a word.
 * The pack is read in place, never copied. Lookups run on [io]; [play] switches to [main] for the player.
 */
class WordAudio(
    private val prefs: SharedPreferences,
    private val resolver: ContentResolver,
    private val player: ClipPlayer,
    private val openPack: (Uri) -> AudioPack = { SqliteAudioPack.open(resolver, it) },
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val main: CoroutineDispatcher = Dispatchers.Main,
) {
    private val lock = Any()
    private var pack: AudioPack? = null

    private val _state = MutableStateFlow(savedState())
    val state: StateFlow<PackState> = _state

    private fun savedUri(): Uri? = prefs.getString(KEY_URI, null)?.let(Uri::parse)

    private fun savedState(): PackState =
        if (savedUri() == null) PackState.Unset else PackState.Ready(prefs.getString(KEY_NAME, null) ?: "audio pack")

    /** Uses the file at [uri] (a document the picker granted read access to) from now on. Returns a message when it can't be used. */
    suspend fun choose(uri: Uri): String? = withContext(io) {
        val opened = try {
            openPack(uri)
        } catch (e: IOException) {
            Log.e(LOG_TAG, "audio pack rejected", e)
            return@withContext "Couldn't use that file: ${e.message}"
        }
        try {
            resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (e: SecurityException) {
            opened.close()
            Log.e(LOG_TAG, "audio pack permission not granted", e)
            return@withContext "Couldn't keep access to that file"
        }
        val name = displayName(uri)
        synchronized(lock) {
            forget(keep = uri)
            pack = opened
            prefs.edit().putString(KEY_URI, uri.toString()).putString(KEY_NAME, name).apply()
        }
        _state.value = PackState.Ready(name)
        null
    }

    /** Stops using the pack and gives back the access to its file. */
    suspend fun clear() = withContext(io) {
        synchronized(lock) { forget() }
        _state.value = PackState.Unset
    }

    /** Closes the open pack and releases the saved file's permission unless it is [keep]; the caller holds [lock]. */
    private fun forget(keep: Uri? = null) {
        pack?.close()
        pack = null
        savedUri()?.takeIf { it != keep }?.let {
            try {
                resolver.releasePersistableUriPermission(it, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (e: SecurityException) {
                Log.w(LOG_TAG, "audio pack permission was already gone", e)
            }
        }
        prefs.edit().remove(KEY_URI).remove(KEY_NAME).apply()
    }

    private fun displayName(uri: Uri): String =
        try {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        } catch (e: RuntimeException) {
            Log.w(LOG_TAG, "audio pack name unavailable", e)
            null
        } ?: "android.db"

    /** The open pack, opened from the saved file when needed; null when none is set or it can't be read. The caller holds [lock]. */
    private fun openPackLocked(): AudioPack? {
        pack?.let { return it }
        val uri = savedUri() ?: return null
        val name = prefs.getString(KEY_NAME, null) ?: "audio pack"
        return try {
            openPack(uri).also {
                pack = it
                _state.value = PackState.Ready(name)
            }
        } catch (e: IOException) {
            Log.e(LOG_TAG, "audio pack unreadable", e)
            _state.value = PackState.Unreadable(name, e.message ?: "cannot open the file")
            null
        }
    }

    /** The best clip for a word and whether it exists, without reading its bytes. Blocks: call off the main thread. */
    private fun bestClip(expression: String, reading: String): AudioClip? = synchronized(lock) {
        val open = openPackLocked() ?: return null
        try {
            findClip(open, expression, reading)
        } catch (e: SQLiteException) {
            Log.e(LOG_TAG, "audio pack query failed", e)
            null
        }
    }

    /** The best clip for a word with its bytes. Blocks: call off the main thread. */
    private fun load(expression: String, reading: String): Pair<AudioClip, ByteArray>? = synchronized(lock) {
        val clip = bestClip(expression, reading) ?: return null
        val bytes = try {
            pack?.read(clip)
        } catch (e: SQLiteException) {
            Log.e(LOG_TAG, "audio clip unreadable", e)
            null
        }
        bytes?.let { clip to it }
    }

    suspend fun hasClip(expression: String, reading: String): Boolean = withContext(io) { bestClip(expression, reading) != null }

    /** Plays the word; false when there is no clip or it won't play. */
    suspend fun play(expression: String, reading: String): Boolean {
        val (_, bytes) = withContext(io) { load(expression, reading) } ?: return false
        return withContext(main) { player.play(bytes) }
    }

    /** Writes the word's clip into [dir] and returns the file (named by the clip's extension), or null. Blocks: call off the main thread. */
    fun exportClip(expression: String, reading: String, dir: File): File? {
        val (clip, bytes) = load(expression, reading) ?: return null
        return try {
            dir.mkdirs()
            File(dir, "shiori_audio_${System.nanoTime()}.${clip.file.substringAfterLast('.', "mp3")}").also { it.writeBytes(bytes) }
        } catch (e: IOException) {
            Log.e(LOG_TAG, "audio clip not written", e)
            null
        }
    }

    private companion object {
        const val KEY_URI = "audio.packUri"
        const val KEY_NAME = "audio.packName"
    }
}

/** MediaPlayer over clip bytes held in memory; a new clip replaces the one playing. */
class MediaClipPlayer : ClipPlayer {
    private var current: MediaPlayer? = null

    override fun play(bytes: ByteArray): Boolean {
        stop()
        val player = MediaPlayer()
        return try {
            player.setAudioAttributes(
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build(),
            )
            player.setDataSource(BytesDataSource(bytes))
            player.setOnPreparedListener { it.start() }
            player.setOnCompletionListener { release(it) }
            player.setOnErrorListener { p, what, extra ->
                Log.e(LOG_TAG, "clip playback failed: $what/$extra")
                release(p)
                true
            }
            current = player
            player.prepareAsync()
            true
        } catch (e: IOException) {
            Log.e(LOG_TAG, "clip not playable", e)
            release(player)
            false
        } catch (e: IllegalStateException) {
            Log.e(LOG_TAG, "clip not playable", e)
            release(player)
            false
        }
    }

    override fun stop() {
        current?.let { release(it) }
    }

    private fun release(p: MediaPlayer) {
        if (current === p) current = null
        p.release()
    }

    private class BytesDataSource(private val bytes: ByteArray) : MediaDataSource() {
        override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
            if (position >= bytes.size) return -1
            val n = minOf(size, bytes.size - position.toInt())
            System.arraycopy(bytes, position.toInt(), buffer, offset, n)
            return n
        }

        override fun getSize(): Long = bytes.size.toLong()

        override fun close() = Unit
    }
}

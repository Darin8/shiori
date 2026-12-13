package app.shiori.backlog

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import app.shiori.LOG_TAG
import app.shiori.capture.AacEncoder
import app.shiori.capture.PcmSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * The last [MAX_ENTRIES] distinct lines of game text from the passes of a session, each with its screenshot and, while
 * game audio is recorded, its voice clip, kept in [dir] so they survive a restart. The one owner of that data: changes
 * are queued and applied in order on [io]; [entries] is the newest-first result.
 *
 * A clip covers the sound from just before its line appeared until the next line appeared, [WINDOW_MS] passed, or the
 * recording stopped ([flushAudio]); [audio] gives the recording while there is one.
 */
class Backlog(
    private val dir: File,
    private val scope: CoroutineScope,
    private val audio: () -> PcmSource? = { null },
    private val encodeVoice: (pcm: ShortArray, sampleRate: Int, out: File) -> Boolean = AacEncoder::encodeVoiceLine,
    private val writeScreenshot: (Bitmap, File) -> Unit = ::writeJpeg,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private sealed interface Command {
        class Add(val frame: Bitmap, val text: String) : Command
        class AttachAudio(val id: Long) : Command
        data object Clear : Command
    }

    private val commands = Channel<Command>(Channel.UNLIMITED)
    private val _entries = MutableStateFlow<List<BacklogEntry>>(emptyList())

    /** Newest first. Empty until the saved backlog has been read. */
    val entries: StateFlow<List<BacklogEntry>> = _entries.asStateFlow()

    private val index = File(dir, INDEX)
    private val windows = AudioWindows()
    @Volatile private var timeout: Job? = null
    private var lastId = 0L

    init {
        scope.launch(io) {
            load()
            for (c in commands) {
                try {
                    handle(c)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: IOException) {
                    Log.e(LOG_TAG, "backlog update failed", e)
                } catch (e: IllegalStateException) {
                    Log.e(LOG_TAG, "backlog update failed", e)
                }
            }
        }
    }

    /** Offers the text of a pass and its [frame]; kept unless it repeats what is already there. Returns at once. */
    fun add(frame: Bitmap, lines: List<String>) {
        val text = entryText(lines)
        if (textKey(text).length >= MIN_KEY_LENGTH) commands.trySend(Command.Add(frame, text))
    }

    fun clear() {
        commands.trySend(Command.Clear)
    }

    /** The recording [source] is about to stop: closes the open clip window now, while its sound is still there. */
    fun flushAudio(source: PcmSource) {
        timeout?.cancel()
        closeWindow(source, source.position, null)
    }

    /** The screenshot of [entry] scaled down to at most [maxWidth] px wide; null when it can't be read. */
    suspend fun screenshot(entry: BacklogEntry, maxWidth: Int): Bitmap? = withContext(io) {
        val file = shotFile(entry.id)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= maxWidth) sample *= 2
        BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
    }

    /** The voice clip of [entry]; null when it has none or can't be read. */
    suspend fun audioBytes(entry: BacklogEntry): ByteArray? = withContext(io) {
        if (!entry.hasAudio) return@withContext null
        try {
            audioFile(entry.id).readBytes()
        } catch (e: IOException) {
            Log.w(LOG_TAG, "backlog clip unreadable", e); null
        }
    }

    /** A copy of the voice clip of [entry] in [target], for a consumer that deletes what it is given; null when none. */
    suspend fun audioCopy(entry: BacklogEntry, target: File): File? = withContext(io) {
        if (!entry.hasAudio) return@withContext null
        try {
            target.mkdirs()
            File(target, "shiori_backlog_${entry.id}.m4a").also {
                Files.copy(audioFile(entry.id).toPath(), it.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } catch (e: IOException) {
            Log.w(LOG_TAG, "backlog clip not copied", e); null
        }
    }

    private fun shotFile(id: Long) = File(dir, "$id.jpg")
    private fun audioFile(id: Long) = File(dir, "$id.m4a")

    private fun handle(c: Command) {
        when (c) {
            is Command.Add -> handleAdd(c.frame, c.text)
            is Command.AttachAudio -> handleAttach(c.id)
            Command.Clear -> handleClear()
        }
    }

    private fun handleAdd(frame: Bitmap, text: String) {
        val kept = _entries.value
        when (judge(textKey(text), kept.map { textKey(it.text) })) {
            Verdict.SKIP -> Unit
            Verdict.UPDATE_NEWEST -> {
                val newest = kept.first()
                dir.mkdirs()
                writeScreenshot(frame, shotFile(newest.id))
                publish(listOf(newest.copy(text = text, updatedAt = now())) + kept.drop(1))
            }
            Verdict.ADD -> {
                val time = now()
                val id = maxOf(time, lastId + 1)
                dir.mkdirs()
                writeScreenshot(frame, shotFile(id))
                lastId = id
                val source = audio()
                val start = source?.let { (it.position - LEAD_MS * it.sampleRate / 1000).coerceAtLeast(0) }
                timeout?.cancel()
                if (source != null && start != null) closeWindow(source, start, null) else windows.drop()
                publish(listOf(BacklogEntry(id, text, time, time, hasAudio = false)) + kept)
                if (start != null) {
                    windows.open(id, start)
                    timeout = scope.launch {
                        delay(WINDOW_MS)
                        audio()?.let { closeWindow(it, it.position, id) }
                    }
                }
            }
        }
    }

    private fun handleAttach(id: Long) {
        val kept = _entries.value
        if (kept.none { it.id == id }) {
            audioFile(id).delete()
            return
        }
        publish(kept.map { if (it.id == id) it.copy(hasAudio = true) else it })
    }

    private fun handleClear() {
        timeout?.cancel()
        windows.drop()
        val old = _entries.value
        _entries.value = emptyList()
        save(emptyList())
        old.forEach { deleteFiles(it.id) }
    }

    /** Closes the open clip window at [end] and encodes its sound in the background; the entry gets it when done. */
    private fun closeWindow(source: PcmSource, end: Long, entryId: Long?) {
        val w = windows.close(end, source.sampleRate * WINDOW_MS / 1000, entryId) ?: return
        val pcm = source.extract(w.from, w.to) ?: return
        scope.launch(io) {
            val file = audioFile(w.entryId)
            if (encodeVoice(pcm, source.sampleRate, file)) commands.trySend(Command.AttachAudio(w.entryId)) else file.delete()
        }
    }

    /** Makes [list] (newest first) the backlog: oldest entries past the cap go, files of dropped entries with them. */
    private fun publish(list: List<BacklogEntry>) {
        val kept = list.take(MAX_ENTRIES)
        _entries.value = kept
        save(kept)
        list.drop(MAX_ENTRIES).forEach { deleteFiles(it.id) }
    }

    private fun deleteFiles(id: Long) {
        shotFile(id).delete()
        audioFile(id).delete()
    }

    private fun save(list: List<BacklogEntry>) {
        try {
            dir.mkdirs()
            // Write-then-replace so a crash mid-write never loses the backlog.
            val tmp = File(dir, "$INDEX.tmp")
            tmp.writeText(BacklogIndex.encode(list))
            Files.move(tmp.toPath(), index.toPath(), StandardCopyOption.REPLACE_EXISTING)
        } catch (e: IOException) {
            Log.e(LOG_TAG, "backlog index not saved", e)
        }
    }

    /** Reads the saved index, drops entries whose screenshot is gone and deletes files no entry owns. */
    private fun load() {
        val saved = try {
            if (index.exists()) BacklogIndex.decode(index.readText()) else emptyList()
        } catch (e: IOException) {
            Log.e(LOG_TAG, "backlog index unreadable", e); emptyList()
        }
        val kept = saved.filter { shotFile(it.id).exists() }
            .map { if (it.hasAudio && !audioFile(it.id).exists()) it.copy(hasAudio = false) else it }
            .take(MAX_ENTRIES)
        val owned = kept.flatMap { e -> listOfNotNull(shotFile(e.id).name, if (e.hasAudio) audioFile(e.id).name else null) } + INDEX
        dir.listFiles()?.filter { it.name !in owned }?.forEach { it.delete() }
        lastId = kept.maxOfOrNull { it.id } ?: 0
        _entries.value = kept
    }

    companion object {
        const val MAX_ENTRIES = 100
        /** A clip never runs longer than this. */
        const val WINDOW_MS = 12_000L
        /** A clip starts this long before its line appeared: the voice often starts first. */
        private const val LEAD_MS = 500L
        private const val INDEX = "index.json"
    }
}

private fun writeJpeg(frame: Bitmap, file: File) {
    file.outputStream().use { if (!frame.compress(Bitmap.CompressFormat.JPEG, 85, it)) throw IOException("JPEG not written") }
}

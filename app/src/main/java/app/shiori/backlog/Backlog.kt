package app.shiori.backlog

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import app.shiori.LOG_TAG
import app.shiori.capture.DecodedPcm
import app.shiori.capture.LineOnset
import app.shiori.capture.PcmSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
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
 * A clip is the line's own voice: the speech that starts between the pass before the line was seen and the pass that saw it,
 * through to where that speech ends, but not the voice of the next line (see [pickLineClip]). It is cut once the next line
 * has been seen and its speech has had time to end, [CLIP_TIMEOUT_MS] after the line was seen, or when the recording stops
 * ([flushAudio]); [audio] gives the recording while there is one. The whole of the sound the cut looked at is kept as the
 * entry's span, so the clip can be re-cut by hand ([loadSpan], [saveClip]).
 *
 * [encodeVoice] picks the voice in a span, writes it to the file and returns the samples it took (null: none, no file).
 * [encodeClip] writes all of the given sound; [decode] reads such a file back. All three block.
 */
class Backlog(
    private val dir: File,
    private val scope: CoroutineScope,
    private val encodeVoice: (pcm: ShortArray, sampleRate: Int, onset: LineOnset, out: File) -> IntRange?,
    private val encodeClip: (pcm: ShortArray, sampleRate: Int, out: File) -> Boolean,
    private val decode: (File) -> DecodedPcm?,
    private val audio: () -> PcmSource? = { null },
    private val writeScreenshot: (Bitmap, File) -> Unit = ::writeJpeg,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val now: () -> Long = System::currentTimeMillis,
    private val spanLeadMs: Long = SPAN_LEAD_MS,
) {
    private sealed interface Command {
        class Add(val frame: Bitmap, val text: String, val position: Long?) : Command
        class Pass(val position: Long) : Command
        class AttachClip(val id: Long, val hasAudio: Boolean, val hasSpan: Boolean, val fromMs: Long?, val toMs: Long?) : Command
        class SaveClip(val id: Long, val fromSample: Int, val toSample: Int, val done: CompletableDeferred<Boolean>) : Command
        data object Clear : Command
    }

    private val commands = Channel<Command>(Channel.UNLIMITED)
    private val _entries = MutableStateFlow<List<BacklogEntry>>(emptyList())

    /** Newest first. Empty until the saved backlog has been read. */
    val entries: StateFlow<List<BacklogEntry>> = _entries.asStateFlow()

    private val index = File(dir, INDEX)
    private val windows = AudioWindows()
    /** How often each reading of the newest entry ([readingsOf]) was seen; it shows the most common one. Queue only. */
    private val readings = HashMap<String, Int>()
    private var readingsOf: Long? = null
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

    /** Where the game-audio recording is now; null while nothing records. Taken when a frame is captured, it dates the pass. */
    fun audioPosition(): Long? = audio()?.position

    /**
     * Offers a pass with its [frame] and the [lines] it read, none when it read nothing; kept unless the text repeats what
     * is already there. Every pass is offered, so the sound position of each is known; [position] is where the recording
     * was when the frame was captured. Returns at once.
     */
    fun add(frame: Bitmap, lines: List<String>, position: Long? = audioPosition()) {
        val text = entryText(lines)
        when {
            textKey(text).length >= MIN_KEY_LENGTH -> commands.trySend(Command.Add(frame, text, position))
            position != null -> commands.trySend(Command.Pass(position))
        }
    }

    fun clear() {
        commands.trySend(Command.Clear)
    }

    /** The recording [source] is about to stop: closes the open clip window now, while its sound is still there. */
    fun flushAudio(source: PcmSource) {
        timeout?.cancel()
        windows.takeAll().forEach { cutClip(source, it) }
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

    /** The voice clip of [entry], decoded for drawing; null when it has none or it can't be read. */
    suspend fun loadClip(entry: BacklogEntry): DecodedPcm? = withContext(io) {
        if (entry.hasAudio) decode(audioFile(entry.id)) else null
    }

    /** The kept sound around the line [id], decoded; null when it has none or it can't be read. */
    suspend fun loadSpan(id: Long): ClipSpan? = withContext(io) {
        val entry = _entries.value.firstOrNull { it.id == id && it.hasSpan } ?: return@withContext null
        decode(spanFile(id))?.let { ClipSpan.of(it.pcm, it.sampleRate, entry) }
    }

    /**
     * Makes samples [fromSample] until [toSample] of the span of [id] its voice clip, queued behind the cuts in progress.
     * False when the entry or its span is gone, the range is empty or encoding fails.
     */
    suspend fun saveClip(id: Long, fromSample: Int, toSample: Int): Boolean {
        val done = CompletableDeferred<Boolean>()
        commands.send(Command.SaveClip(id, fromSample, toSample, done))
        return done.await()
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
    private fun spanFile(id: Long) = File(dir, "$id.span.m4a")

    private fun handle(c: Command) {
        when (c) {
            is Command.Add -> handleAdd(c.frame, c.text, c.position)
            is Command.Pass -> windows.pass(c.position)
            is Command.AttachClip -> handleAttach(c)
            is Command.SaveClip -> handleSave(c)
            Command.Clear -> handleClear()
        }
    }

    private fun handleAdd(frame: Bitmap, text: String, position: Long?) {
        val kept = _entries.value
        when (judge(textKey(text), kept.map { textKey(it.text) })) {
            Verdict.SKIP -> position?.let(windows::pass)
            Verdict.SAME_AS_NEWEST -> {
                position?.let(windows::pass)
                val newest = kept.first()
                if (readingsOf != newest.id) startReadings(newest.id, newest.text)
                readings[text] = (readings[text] ?: 0) + 1
                val shown = mostRead(readings, newest.text)
                if (shown != newest.text) publish(listOf(newest.copy(text = shown, updatedAt = now())) + kept.drop(1))
            }
            Verdict.UPDATE_NEWEST -> {
                position?.let(windows::pass)
                val newest = kept.first()
                dir.mkdirs()
                writeScreenshot(frame, shotFile(newest.id))
                startReadings(newest.id, text)
                publish(listOf(newest.copy(text = text, updatedAt = now())) + kept.drop(1))
            }
            Verdict.ADD -> {
                val time = now()
                val id = maxOf(time, lastId + 1)
                dir.mkdirs()
                writeScreenshot(frame, shotFile(id))
                lastId = id
                startReadings(id, text)
                timeout?.cancel()
                val previous = position?.let { windows.appear(id, it) }
                if (position == null) windows.drop()
                publish(listOf(BacklogEntry(id, text, time, time, hasAudio = false)) + kept)
                if (position != null) {
                    previous?.let(::scheduleCut)
                    timeout = scope.launch {
                        delay(CLIP_TIMEOUT_MS)
                        val source = audio() ?: return@launch
                        windows.closeOpen(id)?.let { cutClip(source, it) }
                    }
                }
            }
        }
    }

    private fun handleAttach(c: Command.AttachClip) {
        val kept = _entries.value
        if (kept.none { it.id == c.id }) {
            deleteFiles(c.id)
            return
        }
        val from = c.fromMs.takeIf { c.hasSpan }
        val to = c.toMs.takeIf { c.hasSpan }
        publish(kept.map {
            if (it.id == c.id) it.copy(hasAudio = c.hasAudio, hasSpan = c.hasSpan, clipFromMs = from, clipToMs = to, autoFromMs = from, autoToMs = to) else it
        })
    }

    private fun handleSave(c: Command.SaveClip) {
        var saved = false
        try {
            saved = saveClipNow(c)
        } finally {
            c.done.complete(saved)
        }
    }

    private fun saveClipNow(c: Command.SaveClip): Boolean {
        val kept = _entries.value
        if (kept.none { it.id == c.id && it.hasSpan }) return false
        val span = decode(spanFile(c.id)) ?: return false
        val from = c.fromSample.coerceIn(0, span.pcm.size)
        val to = c.toSample.coerceIn(0, span.pcm.size)
        if (to <= from) return false
        val tmp = File(dir, "${c.id}.m4a.tmp")
        if (!encodeClip(span.pcm.copyOfRange(from, to), span.sampleRate, tmp)) {
            tmp.delete()
            return false
        }
        Files.move(tmp.toPath(), audioFile(c.id).toPath(), StandardCopyOption.REPLACE_EXISTING)
        val fromMs = from * 1000L / span.sampleRate
        val toMs = to * 1000L / span.sampleRate
        publish(kept.map { if (it.id == c.id) it.copy(hasAudio = true, clipFromMs = fromMs, clipToMs = toMs) else it })
        return true
    }

    private fun startReadings(id: Long, text: String) {
        readings.clear()
        readings[text] = 1
        readingsOf = id
    }

    private fun handleClear() {
        readings.clear()
        readingsOf = null
        timeout?.cancel()
        windows.drop()
        val old = _entries.value
        _entries.value = emptyList()
        save(emptyList())
        old.forEach { deleteFiles(it.id) }
    }

    /** Cuts the clip of [window] once [CUT_WAIT_MS] have passed since the next line appeared (or [MAX_SPAN_MS] since it was seen), so a voice still talking isn't truncated. */
    private fun scheduleCut(window: AudioWindows.Closed) {
        val source = audio() ?: return
        val latest = window.detect + source.msToSamples(MAX_SPAN_MS)
        val ready = minOf((window.cutOff ?: window.detect) + source.msToSamples(CUT_WAIT_MS), latest)
        val wait = (ready - source.position) * 1000 / source.sampleRate
        scope.launch {
            if (wait > 0) delay(wait)
            val current = audio()
            val taken = windows.take(window.entryId)
            if (current != null && taken != null) cutClip(current, taken)
        }
    }

    /** Encodes the voice of [window] in the background; the entry gets the clip when done. */
    private fun cutClip(source: PcmSource, window: AudioWindows.Closed) {
        val end = minOf(source.position, window.detect + source.msToSamples(MAX_SPAN_MS))
        val from = (window.before - source.msToSamples(spanLeadMs)).coerceAtLeast(0)
        val pcm = source.extract(from, end) ?: return
        // extract() clips to what is still held, so the span starts where its length says.
        val start = end - pcm.size
        val onset = LineOnset(
            from = (window.before - source.msToSamples(LEAD_MS) - start).toInt(),
            to = (window.detect + source.msToSamples(TRAIL_MS) - start).toInt(),
            // The next line's voice starts as early before its pass as this one's may.
            cutOff = window.cutOff?.let { (it - source.msToSamples(LEAD_MS) - start).toInt() },
        )
        val rate = source.sampleRate
        scope.launch(io) {
            val clipFile = audioFile(window.entryId)
            val picked = encodeVoice(pcm, rate, onset, clipFile)
            if (picked == null) clipFile.delete()
            // The span keeps the newest SPAN_KEEP_MS; offsets are measured from where it starts.
            val dropped = (pcm.size - (SPAN_KEEP_MS * rate / 1000).toInt()).coerceAtLeast(0)
            val spanFile = spanFile(window.entryId)
            val hasSpan = encodeClip(pcm.copyOfRange(dropped, pcm.size), rate, spanFile)
            if (!hasSpan) spanFile.delete()
            if (picked == null && !hasSpan) return@launch
            val fromMs = picked?.let { maxOf(0L, (it.first - dropped) * 1000L / rate) }
            val toMs = picked?.let { (it.last + 1 - dropped) * 1000L / rate }
            val inSpan = toMs != null && toMs > 0
            commands.trySend(Command.AttachClip(window.entryId, picked != null, hasSpan, fromMs.takeIf { inSpan }, toMs.takeIf { inSpan }))
        }
    }

    private fun PcmSource.msToSamples(ms: Long) = ms * sampleRate / 1000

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
        spanFile(id).delete()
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
            .map { if (it.hasSpan && !spanFile(it.id).exists()) it.copy(hasSpan = false, clipFromMs = null, clipToMs = null, autoFromMs = null, autoToMs = null) else it }
            .take(MAX_ENTRIES)
        val owned = kept.flatMap { e ->
            listOfNotNull(shotFile(e.id).name, if (e.hasAudio) audioFile(e.id).name else null, if (e.hasSpan) spanFile(e.id).name else null)
        } + INDEX
        dir.listFiles()?.filter { it.name !in owned }?.forEach { it.delete() }
        lastId = kept.maxOfOrNull { it.id } ?: 0
        _entries.value = kept
    }

    companion object {
        const val MAX_ENTRIES = 100
        /**
         * A line's voice may start this long before the pass that preceded its detection: subtitles often appear after the
         * voice has begun (up to about 1.3 s in Xenosaga, measured on its opening).
         */
        private const val LEAD_MS = 1_300L
        /** The kept sound starts this long before the pass before the line, so a hand cut can start before the automatic one. */
        private const val SPAN_LEAD_MS = 2_000L
        /** ... and this long after the pass that detected it. */
        private const val TRAIL_MS = 500L
        /** A clip is cut this long after the pass before the next line appeared. */
        private const val CUT_WAIT_MS = 3_000L
        /** The longest clip (12 s), its start up to [TRAIL_MS] after detection, and its padding. */
        private const val MAX_SPAN_MS = 12_000L + TRAIL_MS + 250L
        /** With no next line, the clip is cut this long after its line was seen. */
        private const val CLIP_TIMEOUT_MS = 15_000L
        /** The sound kept around a line for adjusting its clip never runs longer than this. */
        private const val SPAN_KEEP_MS = 20_000L
        private const val INDEX = "index.json"
    }
}

private fun writeJpeg(frame: Bitmap, file: File) {
    file.outputStream().use { if (!frame.compress(Bitmap.CompressFormat.JPEG, 85, it)) throw IOException("JPEG not written") }
}

package app.shiori.capture

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.projection.MediaProjection
import android.util.Log
import app.shiori.LOG_TAG
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.Executors

/**
 * Keeps the last [SECONDS] of the game's sound in memory while a capture session runs, and cuts the latest voice line
 * out of it for a card. RECORD_AUDIO must be granted before [start]. Games that forbid playback capture yield silence.
 */
class GameAudio(private val clips: VoiceClips) : PcmSource {
    private val ring = PcmRing(SAMPLE_RATE * SECONDS)
    private var job: Job? = null
    private var record: AudioRecord? = null

    val recording: Boolean @Synchronized get() = job != null

    /** Called with this recording just before [stop] drops the buffer, so a pending clip can be cut from it. */
    @Volatile var onStopping: ((PcmSource) -> Unit)? = null

    override val sampleRate: Int get() = SAMPLE_RATE
    override val position: Long get() = ring.position
    override fun extract(from: Long, to: Long): ShortArray? = ring.extract(from, to)

    /** Starts recording the sound the [projection] can capture; false when the recorder could not be set up. */
    @SuppressLint("MissingPermission") // The caller checks RECORD_AUDIO.
    @Synchronized
    fun start(projection: MediaProjection): Boolean {
        if (job != null) return true
        val rec = try {
            val capture = AudioPlaybackCaptureConfiguration.Builder(projection)
                .addMatchingUsage(AudioAttributes.USAGE_GAME)
                .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                .build()
            val format = AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(SAMPLE_RATE)
                .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                .build()
            val minBytes = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            AudioRecord.Builder()
                .setAudioPlaybackCaptureConfig(capture)
                .setAudioFormat(format)
                .setBufferSizeInBytes(maxOf(minBytes, CHUNK * 2 * 8))
                .build()
        } catch (e: SecurityException) {
            Log.w(LOG_TAG, "game audio: not permitted", e); return false
        } catch (e: UnsupportedOperationException) {
            Log.w(LOG_TAG, "game audio: capture unsupported", e); return false
        } catch (e: IllegalArgumentException) {
            Log.w(LOG_TAG, "game audio: bad recorder configuration", e); return false
        }
        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            Log.w(LOG_TAG, "game audio: recorder not initialised")
            rec.release()
            return false
        }
        val dispatcher = Executors.newSingleThreadExecutor { Thread(it, "shiori-game-audio") }.asCoroutineDispatcher()
        ring.clear()
        record = rec
        job = CoroutineScope(dispatcher).launch {
            try {
                rec.startRecording()
                val chunk = ShortArray(CHUNK)
                while (isActive) {
                    val n = rec.read(chunk, 0, chunk.size)
                    if (n > 0) ring.write(chunk, n) else if (n < 0) break
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: IllegalStateException) {
                Log.w(LOG_TAG, "game audio: recording failed", e)
            } finally {
                rec.release()
                dispatcher.close()
                // A recorder that died on its own must not look like it is still recording, or it is never restarted.
                synchronized(this@GameAudio) { if (record === rec) { record = null; job = null } }
            }
        }
        Log.i(LOG_TAG, "game audio: recording")
        return true
    }

    /** Stops recording and drops the buffer. Safe to call when not recording. */
    @Synchronized
    fun stop() {
        if (job != null) onStopping?.invoke(this)
        val rec = record
        job?.cancel()
        job = null
        record = null
        // read() blocks until data arrives; stopping makes it return so the loop sees the cancellation.
        if (rec != null) {
            try { rec.stop() } catch (e: IllegalStateException) { /* already stopped or released */ }
        }
        ring.clear()
    }

    /** The latest voice line as an .m4a in [dir], or null when nothing was recorded, it holds no speech or encoding fails. */
    suspend fun voiceLine(dir: File): File? = withContext(Dispatchers.Default) {
        val file = File(dir, "shiori_voice_${System.currentTimeMillis()}.m4a")
        dir.mkdirs()
        if (clips.encodeLatestLine(ring.snapshot(), SAMPLE_RATE, file)) file else null
    }

    companion object {
        const val SAMPLE_RATE = 16_000
        const val SECONDS = 30
        /** 20 ms of samples per read. */
        private const val CHUNK = SAMPLE_RATE / 50
    }
}

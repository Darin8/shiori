package app.shiori.capture

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.util.Log
import app.shiori.LOG_TAG
import java.io.File
import java.io.IOException
import java.nio.ByteOrder

/** Mono PCM16 of an audio file. */
class DecodedPcm(val pcm: ShortArray, val sampleRate: Int)

/** Decodes an audio file written by [AacEncoder] back to mono PCM16 so it can be edited. */
object AacDecoder {
    private const val TIMEOUT_US = 10_000L

    /** Waits for output in a row before a codec that never reports the end is given up on (about 5 s). */
    private const val MAX_IDLE_WAITS = 500

    /** Blocking. Null, with the reason logged, when the file is missing, has no audio track or the codec fails. */
    fun decode(file: File): DecodedPcm? {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(file.path)
            val track = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: return null
            extractor.selectTrack(track)
            val format = extractor.getTrackFormat(track)
            val decoder = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
            codec = decoder
            decoder.configure(format, null, null, 0)
            decoder.start()
            return drain(extractor, decoder, format)
        } catch (e: IOException) {
            Log.w(LOG_TAG, "audio not decoded", e)
        } catch (e: IllegalStateException) {
            Log.w(LOG_TAG, "audio not decoded", e)
        } catch (e: IllegalArgumentException) {
            Log.w(LOG_TAG, "audio not decoded", e)
        } finally {
            try { codec?.stop() } catch (e: IllegalStateException) { /* never started or already stopped */ }
            codec?.release()
            extractor.release()
        }
        return null
    }

    private fun drain(extractor: MediaExtractor, codec: MediaCodec, input: MediaFormat): DecodedPcm {
        var sampleRate = input.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        var channels = input.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        var out = ShortArray(sampleRate * 4)
        var size = 0
        val info = MediaCodec.BufferInfo()
        var inputDone = false
        var outputDone = false
        var idleWaits = 0
        while (!outputDone) {
            if (!inputDone) {
                val index = codec.dequeueInputBuffer(TIMEOUT_US)
                if (index >= 0) {
                    val buffer = codec.getInputBuffer(index)!!
                    val n = extractor.readSampleData(buffer, 0)
                    if (n < 0) {
                        codec.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inputDone = true
                    } else {
                        codec.queueInputBuffer(index, 0, n, extractor.sampleTime, 0)
                        extractor.advance()
                    }
                }
            }
            val index = codec.dequeueOutputBuffer(info, TIMEOUT_US)
            if (index == MediaCodec.INFO_TRY_AGAIN_LATER) {
                if (++idleWaits > MAX_IDLE_WAITS) throw IllegalStateException("decoder stopped producing output")
            } else {
                idleWaits = 0
            }
            when {
                index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    val f = codec.outputFormat
                    sampleRate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                }
                index >= 0 -> {
                    val shorts = codec.getOutputBuffer(index)!!.apply {
                        position(info.offset); limit(info.offset + info.size)
                    }.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                    val frames = shorts.remaining() / channels
                    if (size + frames > out.size) out = out.copyOf(maxOf(out.size * 2, size + frames))
                    repeat(frames) {
                        var sum = 0
                        repeat(channels) { sum += shorts.get() }
                        out[size++] = (sum / channels).toShort()
                    }
                    codec.releaseOutputBuffer(index, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                }
            }
        }
        return DecodedPcm(out.copyOf(size), sampleRate)
    }
}

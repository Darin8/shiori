package app.shiori.capture

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.util.Log
import app.shiori.LOG_TAG
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Encodes mono PCM16 to AAC-LC in an MP4 container (.m4a), which AnkiDroid plays on every Android version. */
object AacEncoder {
    private const val BIT_RATE = 48_000
    private const val TIMEOUT_US = 10_000L

    /**
     * Trims [pcm] to its latest voice line ([pickVoiceLine]) and encodes that to [out]. False, with no file left, when
     * the audio is silent or encoding fails. Blocking.
     */
    fun encodeVoiceLine(pcm: ShortArray, sampleRate: Int, out: File): Boolean {
        val range = pickVoiceLine(pcm, sampleRate) ?: return false
        return try {
            encode(pcm.copyOfRange(range.first, range.last + 1), sampleRate, out)
            true
        } catch (e: IOException) {
            Log.w(LOG_TAG, "game audio: encoding failed", e); out.delete(); false
        } catch (e: IllegalStateException) {
            Log.w(LOG_TAG, "game audio: encoding failed", e); out.delete(); false
        } catch (e: IllegalArgumentException) {
            Log.w(LOG_TAG, "game audio: encoding failed", e); out.delete(); false
        }
    }

    /** Blocking; throws [IOException] or [IllegalStateException] when the codec or muxer fails. */
    fun encode(pcm: ShortArray, sampleRate: Int, out: File) {
        val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sampleRate, 1).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, BIT_RATE)
        }
        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        var muxer: MediaMuxer? = null
        var muxerStarted = false
        try {
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()
            val mux = MediaMuxer(out.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            muxer = mux
            val bytes = ByteBuffer.allocate(pcm.size * 2).order(ByteOrder.LITTLE_ENDIAN)
            bytes.asShortBuffer().put(pcm)
            val info = MediaCodec.BufferInfo()
            var track = -1
            var offset = 0
            var inputDone = false
            var outputDone = false
            while (!outputDone) {
                if (!inputDone) {
                    val index = codec.dequeueInputBuffer(TIMEOUT_US)
                    if (index >= 0) {
                        val input = codec.getInputBuffer(index)!!
                        val n = minOf(input.capacity(), bytes.capacity() - offset)
                        val ptsUs = offset / 2L * 1_000_000L / sampleRate
                        if (n <= 0) {
                            codec.queueInputBuffer(index, 0, 0, ptsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            input.clear()
                            input.put(bytes.array(), offset, n)
                            codec.queueInputBuffer(index, 0, n, ptsUs, 0)
                            offset += n
                        }
                    }
                }
                val index = codec.dequeueOutputBuffer(info, TIMEOUT_US)
                when {
                    index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        track = mux.addTrack(codec.outputFormat)
                        mux.start()
                        muxerStarted = true
                    }
                    index >= 0 -> {
                        val data = codec.getOutputBuffer(index)!!
                        if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0 && info.size > 0) {
                            if (!muxerStarted) throw IOException("the encoder wrote data before its format")
                            data.position(info.offset).limit(info.offset + info.size)
                            mux.writeSampleData(track, data, info)
                        }
                        codec.releaseOutputBuffer(index, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                    }
                }
            }
        } finally {
            try { codec.stop() } catch (e: IllegalStateException) { /* never started or already stopped */ }
            codec.release()
            try {
                if (muxerStarted) muxer?.stop()
            } finally {
                muxer?.release()
            }
        }
    }
}

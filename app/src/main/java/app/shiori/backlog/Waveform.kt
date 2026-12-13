package app.shiori.backlog

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

/** The loudest sample of each of [buckets] equal parts of [pcm], scaled to 0..1. All zeros for no sound. */
fun waveformPeaks(pcm: ShortArray, buckets: Int): FloatArray {
    val peaks = FloatArray(buckets.coerceAtLeast(0))
    if (pcm.isEmpty()) return peaks
    for (i in pcm.indices) {
        val bucket = (i.toLong() * peaks.size / pcm.size).toInt()
        val level = abs(pcm[i].toInt()).coerceAtMost(Short.MAX_VALUE.toInt()) / Short.MAX_VALUE.toFloat()
        if (level > peaks[bucket]) peaks[bucket] = level
    }
    return peaks
}

/** [pcm] (mono PCM16) as a WAV file's bytes, for a player that wants a file. */
fun pcmToWav(pcm: ShortArray, sampleRate: Int): ByteArray {
    val dataBytes = pcm.size * 2
    val buf = ByteBuffer.allocate(44 + dataBytes).order(ByteOrder.LITTLE_ENDIAN)
    buf.put("RIFF".toByteArray()).putInt(36 + dataBytes).put("WAVE".toByteArray())
    buf.put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(1).putInt(sampleRate).putInt(sampleRate * 2).putShort(2).putShort(16)
    buf.put("data".toByteArray()).putInt(dataBytes)
    pcm.forEach { buf.putShort(it) }
    return buf.array()
}

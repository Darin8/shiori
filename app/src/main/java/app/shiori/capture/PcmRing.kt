package app.shiori.capture

/** A stream of mono PCM16 samples addressed by absolute position (samples written since the stream began). */
interface PcmSource {
    val sampleRate: Int

    /** Total samples written so far; the next sample gets this position. */
    val position: Long

    /** Samples in [from, to), clipped to what is still held; null when none of that range is left. */
    fun extract(from: Long, to: Long): ShortArray?
}

/**
 * The newest [capacity] samples of a PCM stream; one thread writes while another takes snapshots. Positions count every
 * sample ever written and never reset, so a range stays addressable (or reports as overwritten) while the stream runs.
 */
class PcmRing(private val capacity: Int) {
    private val buffer = ShortArray(capacity)
    private var next = 0
    private var size = 0
    private var total = 0L

    init {
        require(capacity > 0)
    }

    /** Total samples written; not reset by [clear]. */
    val position: Long @Synchronized get() = total

    @Synchronized
    fun write(samples: ShortArray, count: Int = samples.size) {
        // Only the newest [capacity] samples of an oversized write can survive.
        val skip = (count - capacity).coerceAtLeast(0)
        for (i in skip until count) {
            buffer[next] = samples[i]
            next = (next + 1) % capacity
        }
        size = (size + count - skip).coerceAtMost(capacity)
        total += count
    }

    /** The stored samples, oldest first. */
    @Synchronized
    fun snapshot(): ShortArray {
        val out = ShortArray(size)
        val start = (next - size + capacity) % capacity
        for (i in 0 until size) out[i] = buffer[(start + i) % capacity]
        return out
    }

    /** Samples in [from, to) by absolute position, clipped to the stored range; null when nothing of it is stored. */
    @Synchronized
    fun extract(from: Long, to: Long): ShortArray? {
        val first = maxOf(from, total - size)
        val last = minOf(to, total)
        if (last <= first) return null
        val count = (last - first).toInt()
        val start = (next - (total - first).toInt() + capacity) % capacity
        return ShortArray(count) { buffer[(start + it) % capacity] }
    }

    /** Drops the stored samples; positions keep counting, so ranges written before are reported as overwritten. */
    @Synchronized
    fun clear() {
        next = 0
        size = 0
    }
}

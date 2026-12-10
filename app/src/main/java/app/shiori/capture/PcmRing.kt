package app.shiori.capture

/** The newest [capacity] samples of a PCM stream; one thread writes while another takes snapshots. */
class PcmRing(private val capacity: Int) {
    private val buffer = ShortArray(capacity)
    private var next = 0
    private var size = 0

    init {
        require(capacity > 0)
    }

    @Synchronized
    fun write(samples: ShortArray, count: Int = samples.size) {
        // Only the newest [capacity] samples of an oversized write can survive.
        val skip = (count - capacity).coerceAtLeast(0)
        for (i in skip until count) {
            buffer[next] = samples[i]
            next = (next + 1) % capacity
        }
        size = (size + count - skip).coerceAtMost(capacity)
    }

    /** The stored samples, oldest first. */
    @Synchronized
    fun snapshot(): ShortArray {
        val out = ShortArray(size)
        val start = (next - size + capacity) % capacity
        for (i in 0 until size) out[i] = buffer[(start + i) % capacity]
        return out
    }

    @Synchronized
    fun clear() {
        next = 0
        size = 0
    }
}

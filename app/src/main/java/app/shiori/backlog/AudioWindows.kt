package app.shiori.backlog

/**
 * The span of game sound that belongs to the newest entry: it opens when the entry is created and closes when the next
 * entry is created, after a maximum length, or when the recording stops, whichever comes first. Only the newest entry has
 * one open. Thread-safe.
 */
class AudioWindows {
    /** The entry [entryId] owns the sound from absolute position [from] on. */
    data class Window(val entryId: Long, val from: Long)

    /** A window that closed: cut [from] until [to]. */
    data class Closed(val entryId: Long, val from: Long, val to: Long)

    private var open: Window? = null

    /** Opens the window of [entryId] at [from], replacing any open one (close that first to keep its sound). */
    @Synchronized
    fun open(entryId: Long, from: Long) {
        open = Window(entryId, from)
    }

    /**
     * Closes the open window at [position], cut to at most [maxLength] samples; null when none is open, or when
     * [entryId] is given and the open window belongs to another entry.
     */
    @Synchronized
    fun close(position: Long, maxLength: Long, entryId: Long? = null): Closed? {
        val w = open ?: return null
        if (entryId != null && w.entryId != entryId) return null
        open = null
        return Closed(w.entryId, w.from, minOf(position, w.from + maxLength).coerceAtLeast(w.from))
    }

    /** Forgets the open window without closing it. */
    @Synchronized
    fun drop() {
        open = null
    }
}

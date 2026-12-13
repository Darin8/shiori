package app.shiori.backlog

/**
 * Where in the game sound each backlog line appeared. A line is only noticed by a pass of the screen reader, so it
 * appeared after the pass before it ([Closed.before]) and was seen by the pass that created its entry
 * ([Closed.detect]); its voice starts in between. The line after it appeared after its own `before`, which is the
 * [Closed.cutOff] of this one. Positions are absolute sample positions of the recording. Thread-safe.
 */
class AudioWindows {
    /** The newest entry: no line has followed it yet. */
    data class Window(val entryId: Long, val before: Long, val detect: Long)

    /** A line whose clip can be cut: [cutOff] is null when no next line was seen. */
    data class Closed(val entryId: Long, val before: Long, val detect: Long, val cutOff: Long?)

    private var lastPass: Long? = null
    private var open: Window? = null
    private val pending = ArrayList<Closed>()

    /** A pass that created no entry ran at [position]. */
    @Synchronized
    fun pass(position: Long) {
        lastPass = position
    }

    /**
     * A pass at [position] created the entry [entryId]. The window before it, if any, now ends where this line
     * appeared; it is returned and kept as pending until [take]n.
     */
    @Synchronized
    fun appear(entryId: Long, position: Long): Closed? {
        val before = lastPass ?: position
        val closed = open?.let { Closed(it.entryId, it.before, it.detect, before) }?.also { pending += it }
        open = Window(entryId, before, position)
        lastPass = position
        return closed
    }

    /** Removes and returns the pending window of [entryId]; null when it was already taken. */
    @Synchronized
    fun take(entryId: Long): Closed? {
        val i = pending.indexOfFirst { it.entryId == entryId }
        return if (i < 0) null else pending.removeAt(i)
    }

    /** Closes the newest window when it belongs to [entryId], with no next line. */
    @Synchronized
    fun closeOpen(entryId: Long): Closed? {
        val w = open?.takeIf { it.entryId == entryId } ?: return null
        open = null
        return Closed(w.entryId, w.before, w.detect, null)
    }

    /** Removes and returns every window, oldest first: the pending ones, then the newest with no next line. */
    @Synchronized
    fun takeAll(): List<Closed> {
        val all = pending.toList() + listOfNotNull(open?.let { Closed(it.entryId, it.before, it.detect, null) })
        pending.clear()
        open = null
        return all
    }

    /** Forgets every window and the last pass. */
    @Synchronized
    fun drop() {
        open = null
        pending.clear()
        lastPass = null
    }
}

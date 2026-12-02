package app.shiori.book

/** The place auto bookmark would save once the reader stops moving. Set from the page, taken when the reader leaves. */
class PendingPlace {
    @Volatile private var place: ReadingPosition? = null

    /** A negative [chapter] means nothing is pending. */
    fun set(chapter: Int, offset: Int, fraction: Double) {
        place = if (chapter < 0) null else ReadingPosition(chapter, offset, fraction.coerceIn(0.0, 1.0))
    }

    fun clear() { place = null }

    /** Returns the pending place and forgets it. */
    @Synchronized fun take(): ReadingPosition? = place.also { place = null }
}

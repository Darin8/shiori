package app.shiori.backlog

/**
 * One line of game text kept for later. [id] is also the file stem of its screenshot and voice clip, [createdAt] and
 * [updatedAt] are epoch milliseconds (an update replaces the text and screenshot while the text is still appearing).
 *
 * [hasSpan] says the sound around the line was kept (for adjusting the clip by hand). [clipFromMs] and [clipToMs] are where
 * the voice clip sits in that span, in ms from its start; [autoFromMs] and [autoToMs] are where the automatic cut put it,
 * null when it found no speech.
 */
data class BacklogEntry(
    val id: Long,
    val text: String,
    val createdAt: Long,
    val updatedAt: Long,
    val hasAudio: Boolean,
    val hasSpan: Boolean = false,
    val clipFromMs: Long? = null,
    val clipToMs: Long? = null,
    val autoFromMs: Long? = null,
    val autoToMs: Long? = null,
)

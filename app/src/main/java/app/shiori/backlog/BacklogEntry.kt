package app.shiori.backlog

/**
 * One line of game text kept for later. [id] is also the file stem of its screenshot and voice clip, [createdAt] and
 * [updatedAt] are epoch milliseconds (an update replaces the text and screenshot while the text is still appearing).
 */
data class BacklogEntry(
    val id: Long,
    val text: String,
    val createdAt: Long,
    val updatedAt: Long,
    val hasAudio: Boolean,
)

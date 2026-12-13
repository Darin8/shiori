package app.shiori.backlog

/**
 * The sound around a line, decoded for editing: [pcm] (mono) at [sampleRate], with the voice clip's range [from] until [to]
 * in samples, and where the automatic cut put it ([autoFrom] until [autoTo]; null when it found no speech).
 */
class ClipSpan(
    val pcm: ShortArray,
    val sampleRate: Int,
    val from: Int,
    val to: Int,
    val autoFrom: Int?,
    val autoTo: Int?,
) {
    companion object {
        /** The span of [entry] from its decoded sound. Without saved clip offsets the range is the middle [DEFAULT_CLIP_MS]. */
        fun of(pcm: ShortArray, sampleRate: Int, entry: BacklogEntry): ClipSpan {
            fun sample(ms: Long?) = ms?.let { (it * sampleRate / 1000).toInt().coerceIn(0, pcm.size) }
            val from = sample(entry.clipFromMs)
            val to = sample(entry.clipToMs)
            val auto = sample(entry.autoFromMs)?.let { f -> sample(entry.autoToMs)?.let { t -> f to t } }
            if (from != null && to != null && to > from) return ClipSpan(pcm, sampleRate, from, to, auto?.first, auto?.second)
            val length = minOf(pcm.size, (DEFAULT_CLIP_MS * sampleRate / 1000).toInt())
            val start = (pcm.size - length) / 2
            return ClipSpan(pcm, sampleRate, start, start + length, auto?.first, auto?.second)
        }

        const val DEFAULT_CLIP_MS = 3_000L
    }
}

package app.shiori.backlog

/** What to do with a pass's text against the entries already kept. */
enum class Verdict { SKIP, ADD, UPDATE_NEWEST }

/** The pass's OCR lines, each trimmed, joined with newlines in the order given; blank lines are dropped. */
fun entryText(lines: List<String>): String = lines.map { it.trim() }.filter { it.isNotEmpty() }.joinToString("\n")

/** The text with all whitespace removed: what two passes are compared on. */
fun textKey(text: String): String = text.filterNot { it.isWhitespace() }

/** How many of the newest entries a re-shown text is compared with. */
const val RECENT_COMPARED = 5

/** Fewer characters than this is OCR noise, not a line. */
const val MIN_KEY_LENGTH = 2

/**
 * Decides on [key] against the keys of the kept entries, newest first.
 * - the same as the newest: skip;
 * - the newest is its start (typewriter text still appearing): replace the newest;
 * - it is the start of the newest (text fading out): skip;
 * - equal to any of the [RECENT_COMPARED] newest (a dialogue box shown again): skip;
 * - otherwise a new entry.
 */
fun judge(key: String, recentKeys: List<String>): Verdict {
    if (key.length < MIN_KEY_LENGTH) return Verdict.SKIP
    val newest = recentKeys.firstOrNull() ?: return Verdict.ADD
    return when {
        key == newest -> Verdict.SKIP
        key.startsWith(newest) -> Verdict.UPDATE_NEWEST
        newest.startsWith(key) -> Verdict.SKIP
        key in recentKeys.take(RECENT_COMPARED) -> Verdict.SKIP
        else -> Verdict.ADD
    }
}

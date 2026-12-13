package app.shiori.backlog

import app.shiori.layout.isKanaChar
import app.shiori.layout.isKanjiChar


/** What to do with a pass's text against the entries already kept. */
enum class Verdict { SKIP, ADD, UPDATE_NEWEST, SAME_AS_NEWEST }

/**
 * The pass's OCR lines, each trimmed, joined with newlines in the order given. Dropped: blank lines, lines that aren't
 * mostly Japanese (a logo, the status bar's clock and battery), and a line found whole inside another line of the pass
 * (the detector sometimes returns part of a line a second time).
 */
fun entryText(lines: List<String>): String {
    val kept = lines.map { it.trim() }.filter { it.isNotEmpty() && isJapaneseLine(textKey(it)) }
    return kept.filterIndexed { i, l ->
        val k = textKey(l)
        k.length < MIN_REPEAT_LENGTH || kept.indices.none { j ->
            val other = textKey(kept[j])
            j != i && other.contains(k) && (other.length > k.length || j < i)
        }
    }.joinToString("\n")
}

/** A line this long found inside another line of the same pass is a second read of it, not a line of its own. */
private const val MIN_REPEAT_LENGTH = 4

/** The text with all whitespace removed: what two passes are compared on. */
fun textKey(text: String): String = text.filterNot { it.isWhitespace() }

/** How many of the newest entries a re-shown text is compared with. */
const val RECENT_COMPARED = 5

/** Fewer characters than this is OCR noise, not a line. */
const val MIN_KEY_LENGTH = 2

/**
 * Below this share of kana and kanji a read is not a line of Japanese dialogue: an emulator menu, a status bar
 * ("5046115% 3:19AM 金"), an English title screen. Names in Latin letters (KOS-MOS) stay well above it.
 */
private const val MIN_JAPANESE_SHARE = 0.3f

/** Whether [key] is mostly Japanese text, as dialogue is. */
fun isJapaneseLine(key: String): Boolean =
    key.isNotEmpty() && key.count { isKanaChar(it) || isKanjiChar(it) } >= key.length * MIN_JAPANESE_SHARE

/**
 * Decides on [key] against the keys of the kept entries, newest first. Text that isn't mostly Japanese is skipped.
 * - the newest is its start (typewriter text still appearing): replace the newest;
 * - it is the start of the newest (text fading out): skip;
 * - the newest read again, exactly or with OCR noise ([sameLine]): one more reading of the newest, unless one of the
 *   two holds a part the other missed (detection often loses a line over a bright background): a fuller read replaces
 *   the newest and a partial one is skipped, so partial reads can't outvote the whole line;
 * - the same line as any of the [RECENT_COMPARED] newest (a dialogue box shown again): skip;
 * - otherwise a new entry.
 */
fun judge(key: String, recentKeys: List<String>): Verdict {
    if (key.length < MIN_KEY_LENGTH || !isJapaneseLine(key)) return Verdict.SKIP
    val newest = recentKeys.firstOrNull() ?: return Verdict.ADD
    return when {
        key == newest -> Verdict.SAME_AS_NEWEST
        key.startsWith(newest) -> Verdict.UPDATE_NEWEST
        newest.startsWith(key) -> Verdict.SKIP
        sameLine(key, newest) -> when {
            key.length >= newest.length + MIN_MISSED_PART -> Verdict.UPDATE_NEWEST
            newest.length >= key.length + MIN_MISSED_PART -> Verdict.SKIP
            else -> Verdict.SAME_AS_NEWEST
        }
        recentKeys.take(RECENT_COMPARED).any { sameLine(key, it) } -> Verdict.SKIP
        else -> Verdict.ADD
    }
}

/**
 * Whether two keys are one line read twice. Over a moving background OCR misreads a few characters each pass
 * (主客/主容, 分離/分難), drops or adds a stray character (OK良好よ/良好よ), or picks up the game's own readings above the
 * line; all of those are the same line. Misread characters are allowed only from [MIN_MISREAD_LENGTH] characters on: in
 * shorter lines one character is often the whole difference between two lines (一行目/二行目).
 */
fun sameLine(a: String, b: String): Boolean {
    if (a == b) return true
    val (short, long) = if (a.length <= b.length) a to b else b to a
    if (short.length < MIN_FUZZY_LENGTH) return false
    val noise = (long.length * NOISE_FRACTION).toInt()
    if (long.length >= MIN_MISREAD_LENGTH && (editDistance(a, b) <= noise || bagDistance(a, b) <= noise)) return true
    val allowed = if (short.length >= MIN_MISREAD_LENGTH) (short.length * NOISE_FRACTION).toInt() else 0
    return short.length >= long.length * MIN_CONTAINED_FRACTION && containedDistance(short, long) <= allowed
}

/** A same-line read this many characters longer or shorter than the newest has a part the other missed. */
internal const val MIN_MISSED_PART = 4

/** Below this many characters two keys are too short to call a near match the same line. */
private const val MIN_FUZZY_LENGTH = 3

/** Lines this long or longer may differ by misread characters and still be the same line. */
private const val MIN_MISREAD_LENGTH = 8

/** Up to this share of a line's characters may be misread. */
private const val NOISE_FRACTION = 0.3f

/** A line found inside a longer read is the same line only when it makes up at least this share of it. */
private const val MIN_CONTAINED_FRACTION = 0.4f

/** Levenshtein distance. */
internal fun editDistance(a: String, b: String): Int {
    var prev = IntArray(b.length + 1) { it }
    var cur = IntArray(b.length + 1)
    for (i in 1..a.length) {
        cur[0] = i
        for (j in 1..b.length) {
            cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
        }
        prev = cur.also { cur = prev }
    }
    return prev[b.length]
}

/**
 * How many characters the two hold differently, order ignored: the same lines read in another order (the detector
 * sometimes returns a line twice, or the lines of a subtitle in a different order) count as the same text.
 */
internal fun bagDistance(a: String, b: String): Int {
    val counts = HashMap<Char, Int>()
    a.forEach { counts[it] = (counts[it] ?: 0) + 1 }
    b.forEach { counts[it] = (counts[it] ?: 0) - 1 }
    return maxOf(counts.values.filter { it > 0 }.sum(), -counts.values.filter { it < 0 }.sum())
}

/** The fewest edits that turn [short] into some stretch of [long]. */
internal fun containedDistance(short: String, long: String): Int {
    var prev = IntArray(long.length + 1) // a match may start anywhere in [long]
    var cur = IntArray(long.length + 1)
    for (i in 1..short.length) {
        cur[0] = i
        for (j in 1..long.length) {
            cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + if (short[i - 1] == long[j - 1]) 0 else 1)
        }
        prev = cur.also { cur = prev }
    }
    return prev.min()
}

/** The reading of a line seen most often; on a tie the one it already shows ([current]) stays. */
fun mostRead(counts: Map<String, Int>, current: String): String {
    val best = counts.maxOfOrNull { it.value } ?: return current
    return if ((counts[current] ?: 0) == best) current else counts.entries.first { it.value == best }.key
}

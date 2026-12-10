package app.shiori.dict

/** One pitch-accent pattern of a word: the mora after which the pitch falls (0 = never falls), from one dictionary. */
data class PitchAccent(val dictionary: String, val position: Int)

/** One mora of a reading and whether its pitch is high. */
data class PitchMora(val text: String, val high: Boolean)

private const val SMALL_KANA = "ぁぃぅぇぉゃゅょゎァィゥェォャュョヮ"

/** Splits kana into morae: a small ゃゅょぁぃぅぇぉ (or its katakana form) belongs to the mora before it; ッ, ン and ー count as morae. */
fun splitMorae(kana: String): List<String> {
    val out = ArrayList<String>()
    for (c in kana) {
        if (c in SMALL_KANA && out.isNotEmpty()) out[out.lastIndex] = out.last() + c else out += c.toString()
    }
    return out
}

/** Pitch of each mora of [reading] for a fall after mora [position] (Tokyo accent: the first mora differs from the second; 0 is flat). */
fun pitchPattern(reading: String, position: Int): List<PitchMora> =
    splitMorae(reading).mapIndexed { i, m ->
        val high = when (position) {
            0 -> i > 0
            1 -> i == 0
            else -> i in 1 until position
        }
        PitchMora(m, high)
    }

/** Distinct positions in the order the dictionaries list them. */
fun distinctPositions(pitches: List<PitchAccent>): List<Int> = pitches.map { it.position }.distinct()

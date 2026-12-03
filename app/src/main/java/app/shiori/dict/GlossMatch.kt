package app.shiori.dict

/** How a search result matched, best first (the enum order is the ranking order). */
enum class MatchKind {
    /** The headword or reading equals the query (also romaji), or a gloss equals it (a leading "to " and notes in parentheses ignored). */
    EXACT,
    /** Equal after taking the query apart as an inflected form (食べた finds 食べる). */
    DEINFLECTED,
    /** The query's words appear next to each other in a gloss. */
    WORD,
    /** All of the query's words appear in a gloss, not next to each other. */
    LOOSE,
    /** Headword or reading starts with the query, or a gloss word starts with / is stemmed to it. */
    PREFIX,
}

private val NOTE_PAIR = Regex("""\([^()]*\)""")
private val NOTE_OPEN = Regex("""\(.*$""")
private val NON_WORD = Regex("""[^\p{L}\p{N}]+""")

/** The query as comparable words: lowercase letters and digits, a leading "to" dropped ("to eat" is "eat"), plural stemmed. */
fun glossTokens(s: String, dropParentheses: Boolean = false, stem: Boolean = true): List<String> {
    var t = s.lowercase()
    if (dropParentheses) {
        // Innermost pairs first (notes nest: "dog (Canis (lupus) familiaris)"), then an unclosed note to the end.
        while (NOTE_PAIR.containsMatchIn(t)) t = NOTE_PAIR.replace(t, " ")
        t = NOTE_OPEN.replace(t, " ").replace(")", " ")
    }
    val words = t.split(NON_WORD).filter { it.isNotEmpty() }
    val trimmed = if (words.size > 1 && words[0] == "to") words.drop(1) else words
    return if (stem) trimmed.map { stemWord(it) } else trimmed
}

/** Strips plural endings, enough to treat "cats" and "cat" alike. Applied to both sides of a comparison. */
fun stemWord(w: String): String = when {
    w.length > 4 && w.endsWith("ies") -> w.dropLast(3) + "y"
    w.length > 4 && (w.endsWith("sses") || w.endsWith("ches") || w.endsWith("shes") || w.endsWith("xes")) -> w.dropLast(2)
    w.length > 3 && w.endsWith("s") && !w.endsWith("ss") && !w.endsWith("us") && !w.endsWith("is") -> w.dropLast(1)
    else -> w
}

/** The result of comparing one gloss line with a query: how well it matched and how long the matching line is. */
data class GlossMatch(val kind: MatchKind, val length: Int)

/** Compares one gloss line with the query words (from [glossTokens]). Any line the index returned matches at least by PREFIX. */
fun matchGlossLine(line: String, query: List<String>): GlossMatch {
    val stripped = glossTokens(line, dropParentheses = true)
    val full = glossTokens(line)
    val length = glossTokens(line, dropParentheses = true, stem = false).joinToString(" ").length
    val kind = when {
        query.isEmpty() -> MatchKind.PREFIX
        stripped == query -> MatchKind.EXACT
        containsRun(full, query) -> MatchKind.WORD
        full.containsAll(query) -> MatchKind.LOOSE
        else -> MatchKind.PREFIX
    }
    return GlossMatch(kind, if (length == 0) full.joinToString(" ").length else length)
}

private fun containsRun(hay: List<String>, needle: List<String>): Boolean {
    if (needle.isEmpty() || needle.size > hay.size) return false
    for (i in 0..hay.size - needle.size) if (hay.subList(i, i + needle.size) == needle) return true
    return false
}

/**
 * How early in the entry a gloss line matched, 0 (best) to 7: 0 an exact gloss that is the first of sense 1 (the word's
 * primary meaning), 1 another gloss of sense 1, 2 exact in sense 2 or 3, 3 exact in a later sense, 4 the query as
 * whole words inside a gloss of sense 1 ("to let fly"), 5 the same later, 6 all words but not together, 7 prefix/stem.
 * [index] is the position of the line among the sense's glosses (the index keeps the definition order).
 */
fun glossLevel(kind: MatchKind, sense: Int, index: Int): Int = when (kind) {
    MatchKind.EXACT -> if (sense <= 1) (if (index == 0) 0 else 1) else if (sense <= 3) 2 else 3
    MatchKind.WORD -> if (sense <= 1) 4 else 5
    MatchKind.LOOSE -> 6
    else -> 7
}

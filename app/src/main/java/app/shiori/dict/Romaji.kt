package app.shiori.dict

/** What a typed query looks like. Mixed text (kana/kanji next to Latin letters) is searched as Japanese. */
enum class QueryKind { EMPTY, JAPANESE, LATIN, MIXED }

private fun isJapaneseChar(c: Char) =
    c in 'ぁ'..'ゟ' || c in '゠'..'ヿ' || c in '一'..'鿿' || c in '㐀'..'䶿' || c in '豈'..'﫿' ||
        c == '々' || c == '〆' || c in 'ｦ'..'ﾟ' || Character.isSurrogate(c)

private fun isLatinLetter(c: Char) = c in 'a'..'z' || c in 'A'..'Z' || c in 'À'..'ɏ' || c in '０'..'９' || c in 'Ａ'..'Ｚ' || c in 'ａ'..'ｚ'

fun classifyQuery(q: String): QueryKind {
    val s = q.trim()
    if (s.isEmpty()) return QueryKind.EMPTY
    val jp = s.any { isJapaneseChar(it) }
    val latin = s.any { isLatinLetter(it) }
    return when {
        jp && latin -> QueryKind.MIXED
        jp -> QueryKind.JAPANESE
        else -> QueryKind.LATIN
    }
}

private val SYLLABLES: Map<String, String> = buildMap {
    fun put(kana: String, vararg romaji: String) { for (r in romaji) this@buildMap[r] = kana }
    put("あ", "a"); put("い", "i", "yi"); put("う", "u", "wu"); put("え", "e"); put("お", "o")
    val rows = mapOf(
        "k" to listOf("か", "き", "く", "け", "こ"), "g" to listOf("が", "ぎ", "ぐ", "げ", "ご"),
        "s" to listOf("さ", "し", "す", "せ", "そ"), "z" to listOf("ざ", "じ", "ず", "ぜ", "ぞ"),
        "t" to listOf("た", "ち", "つ", "て", "と"), "d" to listOf("だ", "ぢ", "づ", "で", "ど"),
        "n" to listOf("な", "に", "ぬ", "ね", "の"), "h" to listOf("は", "ひ", "ふ", "へ", "ほ"),
        "b" to listOf("ば", "び", "ぶ", "べ", "ぼ"), "p" to listOf("ぱ", "ぴ", "ぷ", "ぺ", "ぽ"),
        "m" to listOf("ま", "み", "む", "め", "も"), "r" to listOf("ら", "り", "る", "れ", "ろ"),
    )
    val vowels = "aiueo"
    for ((c, kana) in rows) for (i in 0..4) put(kana[i], c + vowels[i])
    put("や", "ya"); put("ゆ", "yu"); put("よ", "yo"); put("わ", "wa"); put("を", "wo"); put("ゐ", "wyi"); put("ゑ", "wye")
    put("し", "si", "shi"); put("ち", "ti", "chi"); put("つ", "tu", "tsu"); put("ふ", "hu", "fu"); put("じ", "zi", "ji")
    put("ぢ", "di"); put("づ", "du", "dzu")
    // Yoon: consonant + y + a/u/o, and the sh/ch/j/zy variants.
    val small = mapOf('a' to "ゃ", 'u' to "ゅ", 'o' to "ょ")
    val yoon = mapOf(
        "ky" to "き", "gy" to "ぎ", "ny" to "に", "hy" to "ひ", "by" to "び", "py" to "ぴ", "my" to "み", "ry" to "り",
        "sh" to "し", "sy" to "し", "ch" to "ち", "ty" to "ち", "cy" to "ち", "j" to "じ", "jy" to "じ", "zy" to "じ",
        "dy" to "ぢ", "dh" to "で", "th" to "て",
    )
    for ((c, k) in yoon) for ((v, s) in small) {
        if (c == "dh" || c == "th") continue
        put(k + s, c + v)
    }
    put("しぇ", "she", "sye"); put("ちぇ", "che", "tye"); put("じぇ", "je", "jye", "zye")
    put("でゃ", "dha"); put("でゅ", "dhu"); put("でょ", "dho"); put("てゃ", "tha"); put("てゅ", "thu"); put("てょ", "tho")
    put("ふぁ", "fa"); put("ふぃ", "fi"); put("ふぇ", "fe"); put("ふぉ", "fo"); put("ふゅ", "fyu")
    put("うぃ", "wi"); put("うぇ", "we"); put("うぉ", "who")
    put("ゔぁ", "va"); put("ゔぃ", "vi"); put("ゔ", "vu"); put("ゔぇ", "ve"); put("ゔぉ", "vo")
    put("いぇ", "ye"); put("つぁ", "tsa"); put("つぃ", "tsi"); put("つぇ", "tse"); put("つぉ", "tso")
    put("ぁ", "xa", "la"); put("ぃ", "xi", "li"); put("ぅ", "xu", "lu"); put("ぇ", "xe", "le"); put("ぉ", "xo", "lo")
    put("ゃ", "xya", "lya"); put("ゅ", "xyu", "lyu"); put("ょ", "xyo", "lyo"); put("っ", "xtu", "ltu", "xtsu", "ltsu")
}

private fun isVowel(c: Char?) = c != null && c in "aiueo"

/**
 * Hiragana for a romaji string (Hepburn and wāpuro spellings), or null when any part of it is not valid romaji.
 * Doubled consonants give っ, "nn"/"n'" and n before a consonant or the end give ん, "-" gives ー, macron vowels give
 * the long vowel (ō is おう, the other four double: ā ああ, ī いい, ū うう, ē ええ). Spaces are not allowed.
 */
fun romajiToKana(input: String): String? {
    val s = buildString {
        for (c in input.trim().lowercase()) when (c) {
            'ā' -> append("aa"); 'ī' -> append("ii"); 'ū' -> append("uu"); 'ē' -> append("ee"); 'ō' -> append("ou")
            'â' -> append("aa"); 'î' -> append("ii"); 'û' -> append("uu"); 'ê' -> append("ee"); 'ô' -> append("ou")
            '’', '‘' -> append('\'')
            else -> append(c)
        }
    }
    if (s.isEmpty()) return null
    val out = StringBuilder()
    var i = 0
    while (i < s.length) {
        val c = s[i]
        if (c == '-' || c == 'ー') { if (out.isEmpty()) return null; out.append('ー'); i++; continue }
        if (c == '\'') return null
        if (c !in 'a'..'z') return null
        // n
        if (c == 'n') {
            val next = s.getOrNull(i + 1)
            if (isVowel(next) || next == 'y') {
                // normal syllable below
            } else if (next == 'n') {
                if (isVowel(s.getOrNull(i + 2)) || s.getOrNull(i + 2) == 'y') { out.append('ん'); i++ } else { out.append('ん'); i += 2 }
                continue
            } else if (next == '\'') { out.append('ん'); i += 2; continue }
            else { out.append('ん'); i++; continue }
        }
        // っ: a doubled consonant, or t before ch
        val next = s.getOrNull(i + 1)
        if (next != null && c != 'n' && c !in "aiueo" && ((c == next) || (c == 't' && next == 'c' && s.getOrNull(i + 2) == 'h'))) {
            out.append('っ'); i++; continue
        }
        var matched = false
        for (len in 4 downTo 1) {
            if (i + len > s.length) continue
            val k = SYLLABLES[s.substring(i, i + len)] ?: continue
            out.append(k); i += len; matched = true; break
        }
        if (!matched) return null
    }
    return out.toString()
}

/** Hiragana to katakana (small kana and ゔ included; ー and everything else unchanged). */
fun toKatakana(s: String): String = buildString {
    for (c in s) append(if (c in 'ぁ'..'ゖ') c + 0x60 else c)
}

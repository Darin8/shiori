package app.shiori.dict

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RomajiTest {
    @Test fun conversions() {
        val cases = listOf(
            "neko" to "ねこ", "taberu" to "たべる", "kanji" to "かんじ", "hashi" to "はし",
            "shi" to "し", "si" to "し", "chi" to "ち", "ti" to "ち", "tsu" to "つ", "tu" to "つ", "fu" to "ふ", "hu" to "ふ",
            "ji" to "じ", "zi" to "じ", "ja" to "じゃ", "jya" to "じゃ", "zya" to "じゃ", "sha" to "しゃ", "sya" to "しゃ",
            "cha" to "ちゃ", "tya" to "ちゃ", "kyou" to "きょう", "toukyou" to "とうきょう", "tōkyō" to "とうきょう",
            "gakkou" to "がっこう", "kitte" to "きって", "matcha" to "まっちゃ", "zasshi" to "ざっし", "nippon" to "にっぽん",
            "san" to "さん", "kanna" to "かんな", "kannai" to "かんない", "konnichiha" to "こんにちは", "konnnichiha" to "こんにちは",
            "shinnyuu" to "しんにゅう", "shin'ya" to "しんや", "senpai" to "せんぱい", "kon'yaku" to "こんやく", "nya" to "にゃ",
            "ra-men" to "らーめん", "ramen" to "らめん", "ā" to "ああ", "ū" to "うう", "KANJI" to "かんじ", "n" to "ん", "nn" to "ん",
            "fa" to "ふぁ", "wo" to "を", "xtu" to "っ", "ltsu" to "っ", "vu" to "ゔ", "je" to "じぇ", "she" to "しぇ",
        )
        for ((romaji, kana) in cases) assertEquals(romaji, kana, romajiToKana(romaji))
    }

    @Test fun invalidStringsGiveNull() {
        for (bad in listOf("", "  ", "cat dog", "to eat", "q", "kyx", "hello1", "abc", "ぬこ", "neko!", "-a", "c", "l", "xyz", "'a", "nk")) {
            assertNull(bad, romajiToKana(bad))
        }
    }

    @Test fun katakana() {
        assertEquals("ネコ", toKatakana("ねこ"))
        assertEquals("ラーメン", toKatakana("らーめん"))
        assertEquals("ヴ", toKatakana("ゔ"))
    }

    @Test fun classification() {
        assertEquals(QueryKind.EMPTY, classifyQuery("  "))
        assertEquals(QueryKind.JAPANESE, classifyQuery("猫"))
        assertEquals(QueryKind.JAPANESE, classifyQuery("ねこ"))
        assertEquals(QueryKind.JAPANESE, classifyQuery("ネコ"))
        assertEquals(QueryKind.JAPANESE, classifyQuery("食べた"))
        assertEquals(QueryKind.JAPANESE, classifyQuery("ｶﾀｶﾅ"))
        assertEquals(QueryKind.LATIN, classifyQuery("neko"))
        assertEquals(QueryKind.LATIN, classifyQuery("to eat"))
        assertEquals(QueryKind.LATIN, classifyQuery("tōkyō"))
        assertEquals(QueryKind.MIXED, classifyQuery("猫cat"))
        assertEquals(QueryKind.MIXED, classifyQuery("a猫"))
    }
}

package app.shiori.dict

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ConjugatorTest {
    private fun forms(word: String, cls: ConjugationClass) = conjugate(word, cls).associate { it.label to it }

    private fun plain(word: String, cls: ConjugationClass) = conjugate(word, cls).associate { it.label to it.plain }

    private fun polite(word: String, cls: ConjugationClass) = conjugate(word, cls).associate { it.label to it.polite }

    @Test fun `ichidan`() {
        val p = plain("食べる", ConjugationClass.ICHIDAN)
        assertEquals("食べる", p["Non-past"])
        assertEquals("食べない", p["Negative"])
        assertEquals("食べた", p["Past"])
        assertEquals("食べなかった", p["Past negative"])
        assertEquals("食べて", p["て-form"])
        assertEquals("食べられる", p["Potential"])
        assertEquals("食べられる", p["Passive"])
        assertEquals("食べさせる", p["Causative"])
        assertEquals("食べよう", p["Volitional"])
        assertEquals("食べろ", p["Imperative"])
        assertEquals("食べれば", p["Conditional ば"])
        assertEquals("食べたら", p["Conditional たら"])
        val q = polite("食べる", ConjugationClass.ICHIDAN)
        assertEquals("食べます", q["Non-past"])
        assertEquals("食べません", q["Negative"])
        assertEquals("食べました", q["Past"])
        assertEquals("食べませんでした", q["Past negative"])
        assertEquals("食べられます", q["Potential"])
        assertEquals("食べましょう", q["Volitional"])
        assertNull(q["て-form"])
    }

    @Test fun `godan endings`() {
        val cases = mapOf(
            "買う" to listOf("買わない", "買った", "買って", "買える", "買われる", "買わせる", "買おう", "買え", "買えば", "買います"),
            "書く" to listOf("書かない", "書いた", "書いて", "書ける", "書かれる", "書かせる", "書こう", "書け", "書けば", "書きます"),
            "泳ぐ" to listOf("泳がない", "泳いだ", "泳いで", "泳げる", "泳がれる", "泳がせる", "泳ごう", "泳げ", "泳げば", "泳ぎます"),
            "話す" to listOf("話さない", "話した", "話して", "話せる", "話される", "話させる", "話そう", "話せ", "話せば", "話します"),
            "待つ" to listOf("待たない", "待った", "待って", "待てる", "待たれる", "待たせる", "待とう", "待て", "待てば", "待ちます"),
            "死ぬ" to listOf("死なない", "死んだ", "死んで", "死ねる", "死なれる", "死なせる", "死のう", "死ね", "死ねば", "死にます"),
            "遊ぶ" to listOf("遊ばない", "遊んだ", "遊んで", "遊べる", "遊ばれる", "遊ばせる", "遊ぼう", "遊べ", "遊べば", "遊びます"),
            "読む" to listOf("読まない", "読んだ", "読んで", "読める", "読まれる", "読ませる", "読もう", "読め", "読めば", "読みます"),
            "帰る" to listOf("帰らない", "帰った", "帰って", "帰れる", "帰られる", "帰らせる", "帰ろう", "帰れ", "帰れば", "帰ります"),
        )
        for ((word, expected) in cases) {
            val p = plain(word, ConjugationClass.GODAN)
            val got = listOf(
                p["Negative"], p["Past"], p["て-form"], p["Potential"], p["Passive"], p["Causative"],
                p["Volitional"], p["Imperative"], p["Conditional ば"], polite(word, ConjugationClass.GODAN)["Non-past"],
            )
            assertEquals(word, expected, got)
        }
    }

    @Test fun `godan polite and tara`() {
        val q = polite("書く", ConjugationClass.GODAN)
        assertEquals("書きません", q["Negative"])
        assertEquals("書きました", q["Past"])
        assertEquals("書きませんでした", q["Past negative"])
        assertEquals("書けます", q["Potential"])
        assertEquals("書きましょう", q["Volitional"])
        assertEquals("書いたら", plain("書く", ConjugationClass.GODAN)["Conditional たら"])
        assertEquals("書かなかった", plain("書く", ConjugationClass.GODAN)["Past negative"])
    }

    @Test fun `iku is irregular in the past and te form only`() {
        val p = plain("行く", ConjugationClass.GODAN_IKU)
        assertEquals("行った", p["Past"])
        assertEquals("行って", p["て-form"])
        assertEquals("行かない", p["Negative"])
        assertEquals("行ったら", p["Conditional たら"])
        assertEquals("行きます", polite("行く", ConjugationClass.GODAN_IKU)["Non-past"])
    }

    @Test fun `aru has no verbal negative stem and no derived forms`() {
        val p = plain("ある", ConjugationClass.GODAN_ARU)
        assertEquals("ない", p["Negative"])
        assertEquals("なかった", p["Past negative"])
        assertEquals("あった", p["Past"])
        assertEquals("あって", p["て-form"])
        assertEquals("あれば", p["Conditional ば"])
        assertNull(p["Potential"])
        assertNull(p["Passive"])
        assertNull(p["Causative"])
        assertNull(p["Imperative"])
        assertEquals("あります", polite("ある", ConjugationClass.GODAN_ARU)["Non-past"])
        assertEquals("ありません", polite("ある", ConjugationClass.GODAN_ARU)["Negative"])
    }

    @Test fun `v5u-s takes the old te form`() {
        val p = plain("問う", ConjugationClass.GODAN_U_SPECIAL)
        assertEquals("問うた", p["Past"])
        assertEquals("問うて", p["て-form"])
        assertEquals("問わない", p["Negative"])
    }

    @Test fun `honorific godan verbs use い`() {
        assertEquals("いらっしゃいます", polite("いらっしゃる", ConjugationClass.GODAN_HONORIFIC)["Non-past"])
        assertEquals("いらっしゃい", plain("いらっしゃる", ConjugationClass.GODAN_HONORIFIC)["Imperative"])
        assertEquals("いらっしゃった", plain("いらっしゃる", ConjugationClass.GODAN_HONORIFIC)["Past"])
    }

    @Test fun `kuru in kanji and kana`() {
        val k = plain("来る", ConjugationClass.KURU)
        assertEquals("来ない", k["Negative"])
        assertEquals("来た", k["Past"])
        assertEquals("来て", k["て-form"])
        assertEquals("来られる", k["Potential"])
        assertEquals("来させる", k["Causative"])
        assertEquals("来よう", k["Volitional"])
        assertEquals("来い", k["Imperative"])
        assertEquals("来れば", k["Conditional ば"])
        assertEquals("来ます", polite("来る", ConjugationClass.KURU)["Non-past"])
        val h = plain("くる", ConjugationClass.KURU)
        assertEquals("こない", h["Negative"])
        assertEquals("きた", h["Past"])
        assertEquals("こい", h["Imperative"])
        assertEquals("くれば", h["Conditional ば"])
        assertEquals("きます", polite("くる", ConjugationClass.KURU)["Non-past"])
        assertEquals("持って来ない", plain("持って来る", ConjugationClass.KURU)["Negative"])
    }

    @Test fun `suru and noun plus suru`() {
        for ((word, prefix) in listOf("する" to "", "勉強する" to "勉強")) {
            val p = plain(word, ConjugationClass.SURU)
            assertEquals(prefix + "しない", p["Negative"])
            assertEquals(prefix + "した", p["Past"])
            assertEquals(prefix + "して", p["て-form"])
            assertEquals(prefix + "できる", p["Potential"])
            assertEquals(prefix + "される", p["Passive"])
            assertEquals(prefix + "させる", p["Causative"])
            assertEquals(prefix + "しよう", p["Volitional"])
            assertEquals(prefix + "しろ", p["Imperative"])
            assertEquals(prefix + "すれば", p["Conditional ば"])
            assertEquals(prefix + "したら", p["Conditional たら"])
            assertEquals(prefix + "します", polite(word, ConjugationClass.SURU)["Non-past"])
            assertEquals(prefix + "できます", polite(word, ConjugationClass.SURU)["Potential"])
        }
    }

    @Test fun `i-adjective`() {
        val f = forms("高い", ConjugationClass.ADJ_I)
        assertEquals("高い" to "高いです", f.getValue("Non-past").plain to f.getValue("Non-past").polite)
        assertEquals("高くない" to "高くないです", f.getValue("Negative").plain to f.getValue("Negative").polite)
        assertEquals("高かった" to "高かったです", f.getValue("Past").plain to f.getValue("Past").polite)
        assertEquals("高くなかった" to "高くなかったです", f.getValue("Past negative").plain to f.getValue("Past negative").polite)
        assertEquals("高くて", f.getValue("て-form").plain)
        assertEquals("高ければ", f.getValue("Conditional ば").plain)
        assertEquals("高かったら", f.getValue("Conditional たら").plain)
        assertNull(f["Potential"])
    }

    @Test fun `ii is built on yoi`() {
        val f = plain("いい", ConjugationClass.ADJ_II)
        assertEquals("いい", f["Non-past"])
        assertEquals("よくない", f["Negative"])
        assertEquals("よかった", f["Past"])
        assertEquals("よくなかった", f["Past negative"])
        assertEquals("よくて", f["て-form"])
        assertEquals("よければ", f["Conditional ば"])
        assertEquals("かっこよかった", plain("かっこいい", ConjugationClass.ADJ_II)["Past"])
        assertEquals("よかったです", polite("いい", ConjugationClass.ADJ_II)["Past"])
    }

    @Test fun `ない as an adjective`() {
        assertEquals("なかった", plain("ない", ConjugationClass.ADJ_I)["Past"])
    }

    @Test fun `class from rules and tags`() {
        assertEquals(ConjugationClass.ICHIDAN, conjugationClass("食べる", setOf("v1"), listOf("vt")))
        assertEquals(ConjugationClass.GODAN, conjugationClass("書く", setOf("v5"), listOf("v5k")))
        assertEquals(ConjugationClass.GODAN_IKU, conjugationClass("行く", setOf("v5"), listOf("v5k-s")))
        assertEquals(ConjugationClass.GODAN_IKU, conjugationClass("行く", setOf("v5"), emptyList()))
        assertEquals(ConjugationClass.GODAN_ARU, conjugationClass("ある", setOf("v5"), listOf("v5r-i")))
        assertEquals(ConjugationClass.GODAN_U_SPECIAL, conjugationClass("問う", setOf("v5"), listOf("v5u-s")))
        assertEquals(ConjugationClass.GODAN_HONORIFIC, conjugationClass("下さる", setOf("v5"), listOf("v5aru")))
        assertEquals(ConjugationClass.KURU, conjugationClass("来る", setOf("vk"), emptyList()))
        assertEquals(ConjugationClass.SURU, conjugationClass("勉強する", setOf("vs"), listOf("vs-s")))
        assertEquals(ConjugationClass.SURU, conjugationClass("する", setOf("vs"), listOf("vs-i")))
        assertEquals(ConjugationClass.ADJ_I, conjugationClass("高い", setOf("adj-i"), emptyList()))
        assertEquals(ConjugationClass.ADJ_II, conjugationClass("いい", setOf("adj-i"), listOf("adj-ix")))
    }

    @Test fun `nouns and na-adjectives do not conjugate`() {
        assertNull(conjugationClass("猫", emptyList<String>().toSet(), listOf("n")))
        assertNull(conjugationClass("静か", emptySet(), listOf("adj-na")))
        // A noun that takes する is not a suru verb unless it ends in する.
        assertNull(conjugationClass("勉強", setOf("vs"), listOf("n", "vs")))
    }
}

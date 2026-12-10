package app.shiori.dict

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KanjiTest {
    private class FakeStore(
        val info: Map<String, KanjiInfo> = emptyMap(),
        val strokes: Map<String, KanjiStrokes> = emptyMap(),
        val kinds: Set<String> = emptySet(),
    ) : KanjiStore {
        override fun kanji(characters: List<String>) = info.filterKeys { it in characters }
        override fun strokes(characters: List<String>) = strokes.filterKeys { it in characters }
        override fun hasDictionaryOfKind(kind: String) = kind in kinds
    }

    private fun info(c: String, stats: Map<String, String> = emptyMap()) =
        KanjiInfo(c, listOf("キョウ"), listOf("はし"), listOf("bridge"), emptyList(), stats)

    @Test fun `headword kanji are distinct and in order of appearance`() {
        assertEquals(listOf("食", "物"), headwordKanji("食べ物"))
        assertEquals(listOf("人", "間"), headwordKanji("人間人"))
        assertEquals(emptyList<String>(), headwordKanji("たべる"))
        assertEquals(listOf("𠮟"), headwordKanji("𠮟る"))
        assertEquals(listOf("橋"), headwordKanji("々橋ー"))
    }

    @Test fun `section pairs each kanji with its data and says what is installed`() {
        val strokes = KanjiStrokes(listOf("M0,0"), emptyList())
        val lookup = KanjiLookup(FakeStore(mapOf("橋" to info("橋")), mapOf("物" to strokes), setOf(KIND_STROKES)))
        val section = lookup.section("橋物")
        assertEquals(listOf("橋", "物"), section.cards.map { it.character })
        assertEquals(info("橋"), section.cards[0].info)
        assertNull(section.cards[0].strokes)
        assertNull(section.cards[1].info)
        assertEquals(strokes, section.cards[1].strokes)
        assertTrue(section.hasStrokeData)
        assertFalse(section.hasKanjiData)
    }

    @Test fun `a word without kanji has no cards`() {
        assertTrue(KanjiLookup(FakeStore()).section("ありがとう").cards.isEmpty())
    }

    @Test fun `summary and labels read the stats`() {
        val k = info("亜", mapOf("strokes" to "7", "grade" to "8", "jlpt" to "1"))
        assertEquals(7, k.strokeCount)
        assertEquals("7 strokes · Jōyō, secondary school · JLPT level 1", k.summary)
        assertEquals("Grade 3", info("橋", mapOf("grade" to "3")).gradeLabel)
        assertEquals("Jinmeiyō", info("娃", mapOf("grade" to "9")).gradeLabel)
        assertEquals("1 stroke", info("一", mapOf("strokes" to "1")).summary)
        assertEquals("", info("橋").summary)
    }

    @Test fun `kanji row parses from its stored columns`() {
        val k = parseKanjiInfo("亜", "ア", "つ.ぐ", "jouyou", """["Asia","rank next"]""", """{"strokes":"7","jlpt":"1"}""")
        assertEquals(listOf("ア"), k.onyomi)
        assertEquals(listOf("つ.ぐ"), k.kunyomi)
        assertEquals(listOf("Asia", "rank next"), k.meanings)
        assertEquals(listOf("jouyou"), k.tags)
        assertEquals(mapOf("strokes" to "7", "jlpt" to "1"), k.stats)
        assertEquals(emptyList<String>(), parseKanjiInfo("x", "", "", "", "not json", "{").meanings)
    }

    @Test fun `strokes survive the stored encoding`() {
        val s = KanjiStrokes(listOf("M1,2c3,4,5,6,7,8", "M9,9h5"), listOf(StrokeNumber(5.25f, 39.13f), StrokeNumber(18.5f, 15.13f)))
        val (paths, numbers) = encodeStrokes(s)
        assertEquals(s, decodeStrokes(paths, numbers))
    }

    @Test fun `KanjiVG svg gives paths in order and number positions`() {
        val svg = """
            <svg><g id="kvg:StrokePaths_06a4b"><g id="kvg:06a4b" kvg:element="橋">
            <path id="kvg:06a4b-s1" kvg:type="㇐" d="M11.65,37.72c2.35,0.53"/>
            <g><path id="kvg:06a4b-s2" kvg:type="㇑" d="M28.1,14.75c1.33,1.33"/></g>
            </g></g><g id="kvg:StrokeNumbers_06a4b">
            <text transform="matrix(1 0 0 1 5.25 39.13)">1</text>
            <text transform="matrix(1 0 0 1 18.50 49.50)">2</text></g></svg>
        """.trimIndent()
        val s = parseKanjiVgSvg(svg)!!
        assertEquals(listOf("M11.65,37.72c2.35,0.53", "M28.1,14.75c1.33,1.33"), s.paths)
        assertEquals(listOf(StrokeNumber(5.25f, 39.13f), StrokeNumber(18.5f, 49.5f)), s.numbers)
        assertNull(parseKanjiVgSvg("<svg></svg>"))
    }

    @Test fun `common badge reads priority tags`() {
        fun result(vararg tags: String): LookupResult {
            val e = TermEntry("猫", "ねこ", emptySet(), 0, "[]", 1, "D", tags.toList())
            return LookupResult(e, "猫", emptyList(), emptyList())
        }
        assertTrue(result("1", "P").isCommon)
        assertTrue(result("priority form").isCommon)
        assertFalse(result("1", "n").isCommon)
    }
}

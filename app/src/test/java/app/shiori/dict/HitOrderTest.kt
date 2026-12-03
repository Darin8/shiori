package app.shiori.dict

import org.junit.Assert.assertEquals
import org.junit.Test

class HitOrderTest {
    private fun hit(
        word: String, kind: MatchKind, base: Int = -200, both: Boolean = false, freq: Int = Int.MAX_VALUE,
        sense: Int = 0, len: Int = 0, count: Int = 0, prefix: Int = 0,
    ) = SearchHit(word, word, "D", base, kind, both, freq, sense, len, count, prefix)

    private fun order(vararg hits: SearchHit) = hits.sortedWith(hitOrder).map { it.expression }

    @Test fun kindBeatsCommonness() {
        assertEquals(
            listOf("exact", "word", "prefix"),
            order(hit("prefix", MatchKind.PREFIX, 1999800), hit("word", MatchKind.WORD, 1999800), hit("exact", MatchKind.EXACT, -20200)),
        )
    }

    @Test fun deinflectedAfterExactBeforeWord() {
        assertEquals(listOf("a", "b", "c"), order(hit("c", MatchKind.WORD), hit("b", MatchKind.DEINFLECTED), hit("a", MatchKind.EXACT)))
    }

    @Test fun bothWaysBeatsOthersOfTheSameTierOnly() {
        assertEquals(
            listOf("kanji", "feel", "given-name"),
            order(
                hit("given-name", MatchKind.EXACT, -200, both = true), hit("feel", MatchKind.EXACT, 1999800),
                hit("kanji", MatchKind.EXACT, 1989800, both = true),
            ),
        )
    }

    @Test fun commonBeforeOrdinaryBeforeRare() {
        assertEquals(
            listOf("common", "some", "plain", "rare"),
            order(
                hit("rare", MatchKind.EXACT, -10200), hit("plain", MatchKind.EXACT, -200),
                hit("some", MatchKind.EXACT, 999800), hit("common", MatchKind.EXACT, 1999800),
            ),
        )
    }

    @Test fun frequencyBreaksTiesInCommonness() {
        assertEquals(listOf("b", "a", "c"), order(hit("a", MatchKind.EXACT, freq = 900), hit("b", MatchKind.EXACT, freq = 20), hit("c", MatchKind.EXACT)))
    }

    @Test fun earlierSenseFirst() {
        assertEquals(listOf("s1", "s2"), order(hit("s2", MatchKind.EXACT, sense = 2, len = 1), hit("s1", MatchKind.EXACT, sense = 1, len = 9)))
    }

    @Test fun shorterGlossThenFewerGlosses() {
        assertEquals(
            listOf("short", "alone", "crowded"),
            order(
                hit("crowded", MatchKind.EXACT, sense = 1, len = 4, count = 3),
                hit("alone", MatchKind.EXACT, sense = 1, len = 4, count = 1),
                hit("short", MatchKind.EXACT, sense = 1, len = 3, count = 2),
            ),
        )
    }

    @Test fun shorterPrefixMatchFirst() {
        assertEquals(listOf("たべ", "たべもの"), order(hit("たべもの", MatchKind.PREFIX, prefix = 4), hit("たべ", MatchKind.PREFIX, prefix = 2)))
    }

    @Test fun commonChip() {
        assertEquals(true, hit("a", MatchKind.EXACT, 1999800).common)
        assertEquals(false, hit("a", MatchKind.EXACT, 999800).common)
        assertEquals(false, hit("a", MatchKind.EXACT, -200).common)
    }

    @Test fun posLabelsAreReadable() {
        assertEquals(listOf("Ichidan verb", "Transitive"), posLabels(listOf("v1", "vt")))
        assertEquals(listOf("Godan verb"), posLabels(listOf("v5k-s", "v5u")))
        assertEquals(listOf("weird"), posLabels(listOf("weird")))
    }

    @Test fun commonWordWithWeakerMatchBeatsRareExactButPrimaryMeaningWins() {
        val rare = rankScore(null, Ranking.LEVEL_PENALTY[1], false, false, commonPoints(null, -200, false))
        val commonWord = rankScore(null, Ranking.LEVEL_PENALTY[4], false, false, commonPoints(500, 1999800, true))
        val primary = rankScore(null, 0, true, false, commonPoints(500, 1999800, true))
        assertEquals(true, commonWord > rare)
        assertEquals(true, primary > commonWord)
    }

    @Test fun japanesePrefixNeverBeatsExactEvenWhenCommon() {
        val exactRare = rankScore(MatchKind.EXACT, null, false, false, 0)
        val prefixCommon = rankScore(MatchKind.PREFIX, null, false, false, 6)
        assertEquals(true, exactRare > prefixCommon)
    }

    @Test fun frequencyBuckets() {
        assertEquals(6, commonPoints(1000, 0, true))
        assertEquals(3, commonPoints(50_000, 0, true))
        assertEquals(2, commonPoints(60_000, 0, true))
        assertEquals(2, commonPoints(null, 1999800, true))
        assertEquals(4, commonPoints(null, 1999800, false))
    }
}

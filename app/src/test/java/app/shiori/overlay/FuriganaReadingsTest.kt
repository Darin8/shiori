package app.shiori.overlay

import app.shiori.ocr.Box
import app.shiori.ocr.OcrChar
import app.shiori.ocr.OcrLine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FuriganaReadingsTest {
    private val dict = mapOf(
        "今日" to HeadwordMatch("今日", "今日", "きょう"),
        "天気" to HeadwordMatch("天気", "天気", "てんき"),
        "食べた" to HeadwordMatch("食べた", "食べる", "たべる"),
        "お金" to HeadwordMatch("お金", "お金", "おかね"),
        "は" to HeadwordMatch("は", "は", "は"),
        "を" to HeadwordMatch("を", "を", "を"),
        "見る" to HeadwordMatch("見る", "見る", "みる"),
    )

    /** Longest dictionary key that starts at the position, like a real lookup. */
    private fun match(text: String, i: Int) = dict.entries.filter { text.startsWith(it.key, i) }.maxByOrNull { it.key.length }?.value

    private fun runs(text: String) = rubyRuns(text) { match(text, it) }

    @Test fun readingsGoOverKanjiOnly() {
        assertEquals(listOf(RubyRun(0, 2, "きょう"), RubyRun(3, 5, "てんき")), runs("今日は天気"))
    }

    @Test fun okuriganaStaysPlain() {
        assertEquals(listOf(RubyRun(0, 1, "み")), runs("見る"))
    }

    @Test fun inflectedFormKeepsTheStemReading() {
        assertEquals(listOf(RubyRun(0, 1, "た")), runs("食べた"))
    }

    @Test fun matchStartingInKanaStillGetsItsKanjiReading() {
        assertEquals(listOf(RubyRun(1, 2, "かね")), runs("お金"))
    }

    @Test fun kanaOnlyTextIsNotLookedUp() {
        var calls = 0
        assertTrue(rubyRuns("ははをはは") { calls++; null }.isEmpty())
        assertEquals(0, calls)
    }

    @Test fun scanContinuesAfterTheMatch() {
        val seen = mutableListOf<Int>()
        rubyRuns("今日天気") { i -> seen += i; match("今日天気", i) }
        assertEquals(listOf(0, 2), seen)
    }

    @Test fun kanaMatchIsSkippedWholeBeforeAKanjiWord() {
        assertEquals(listOf(RubyRun(2, 3, "み")), runs("はを見る"))
    }

    @Test fun missingMatchMovesOneCharacterOn() {
        assertEquals(listOf(RubyRun(2, 4, "てんき")), rubyRuns("猫は天気") { i -> if (i >= 2) match("猫は天気", i) else null })
    }

    @Test fun punctuationBreaksTheKanaLookahead() {
        var calls = 0
        rubyRuns("あ、い、漢") { calls++; null }
        assertEquals(1, calls)
    }

    private fun line(text: String, vertical: Boolean = false): OcrLine {
        val chars = text.mapIndexed { i, c ->
            OcrChar(
                c.toString(),
                if (vertical) Box(100f, 10f * i, 130f, 10f * (i + 1)) else Box(10f * i, 100f, 10f * (i + 1), 130f),
            )
        }
        val box = Box(chars.minOf { it.box.left }, chars.minOf { it.box.top }, chars.maxOf { it.box.right }, chars.maxOf { it.box.bottom })
        return OcrLine(text, box, chars, vertical)
    }

    @Test fun marksCoverTheirCharactersBoxes() {
        val marks = rubyMarks(line("今日は天気"), runs("今日は天気"))
        assertEquals(
            listOf(RubyMark("きょう", Box(0f, 100f, 20f, 130f), false, 30f), RubyMark("てんき", Box(30f, 100f, 50f, 130f), false, 30f)),
            marks,
        )
    }

    @Test fun verticalMarkUsesColumnWidthAsThickness() {
        val m = rubyMarks(line("見る", vertical = true), runs("見る")).single()
        assertEquals(RubyMark("み", Box(100f, 0f, 130f, 10f), true, 30f), m)
    }

    @Test fun surrogatePairCharactersKeepOffsetsAligned() {
        val chars = listOf(
            OcrChar("𠮷", Box(0f, 0f, 10f, 10f)), OcrChar("天", Box(10f, 0f, 20f, 10f)), OcrChar("気", Box(20f, 0f, 30f, 10f)),
        )
        val l = OcrLine("𠮷天気", Box(0f, 0f, 30f, 10f), chars, false)
        val m = rubyMarks(l, listOf(RubyRun(2, 4, "てんき"))).single()
        assertEquals(Box(10f, 0f, 30f, 10f), m.box)
    }

    @Test fun runOutsideTheCharsGivesNoMark() {
        assertTrue(rubyMarks(line("天気"), listOf(RubyRun(5, 7, "x"))).isEmpty())
    }

    @Test fun textSizeIsAboutHalfTheLineAndShrinksToFitButNeverBelowTheFloor() {
        assertEquals(13.5f, rubyTextSize(30f, 100f, 3, 6f), 0.001f)
        assertEquals(10f, rubyTextSize(30f, 15f, 3, 6f), 0.001f)
        assertEquals(9f, rubyTextSize(30f, 1f, 10, 9f), 0.001f)
        assertEquals(9f, rubyTextSize(10f, 100f, 2, 9f), 0.001f)
    }

    @Test fun readingsAreCachedPerLineText() {
        var calls = 0
        val r = FuriganaReadings({ t, i -> calls++; match(t, i) })
        val first = r.runs("今日は天気")
        val n = calls
        assertEquals(first, r.runs("今日は天気"))
        assertEquals(n, calls)
        assertEquals(2, r.marksFor(listOf(line("今日は天気"))).size)
        assertEquals(n, calls)
    }

    @Test fun cacheEvictsTheLeastRecentlyUsedLine() {
        var calls = 0
        val r = FuriganaReadings({ t, i -> calls++; match(t, i) }, capacity = 1)
        r.runs("今日")
        r.runs("天気")
        val n = calls
        r.runs("今日")
        assertTrue(calls > n)
    }

    @Test fun knownWordsGetNoReadingButStillConsumeTheirText() {
        val runs = rubyRuns("今日は天気", { it.expression == "今日" }) { match("今日は天気", it) }
        assertEquals(listOf(RubyRun(3, 5, "てんき")), runs)
    }

    @Test fun cachedReadingsFollowTheKnownSet() {
        var known: Set<String> = emptySet()
        val r = FuriganaReadings({ t, i -> match(t, i) }, { known })
        assertEquals(2, r.runs("今日は天気").size)
        known = setOf("てんき", "天気")
        assertEquals(listOf(RubyRun(0, 2, "きょう")), r.runs("今日は天気"))
    }
}

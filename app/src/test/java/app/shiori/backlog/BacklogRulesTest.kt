package app.shiori.backlog

import org.junit.Assert.assertEquals
import org.junit.Test

class BacklogRulesTest {
    private fun key(s: String) = textKey(s)

    @Test fun `text is the trimmed lines joined with newlines in order`() {
        assertEquals("一行目\n二行目", entryText(listOf(" 一行目 ", "二行目\t")))
    }

    @Test fun `blank lines are dropped from the text`() {
        assertEquals("あ", entryText(listOf("  ", "あ", "")))
    }

    @Test fun `the key has no whitespace at all`() {
        assertEquals("一行目二行目です", textKey("一行目\n二行目 です"))
        assertEquals("ab", textKey("a　b"))
    }

    @Test fun `the first line is added`() {
        assertEquals(Verdict.ADD, judge(key("こんにちは"), emptyList()))
    }

    @Test fun `keys shorter than two characters are skipped`() {
        assertEquals(Verdict.SKIP, judge("あ", emptyList()))
        assertEquals(Verdict.SKIP, judge("", listOf("こんにちは")))
    }

    @Test fun `the same key as the newest is skipped even with other whitespace`() {
        assertEquals(Verdict.SKIP, judge(key("こん にちは"), listOf(key("こんにちは"))))
    }

    @Test fun `text still appearing replaces the newest`() {
        assertEquals(Verdict.UPDATE_NEWEST, judge(key("こんにちは、元気"), listOf(key("こんにち"), key("前"))))
    }

    @Test fun `text fading out is skipped`() {
        assertEquals(Verdict.SKIP, judge(key("こんにち"), listOf(key("こんにちは、元気"))))
    }

    @Test fun `a text equal to one of the five newest is skipped`() {
        assertEquals(Verdict.SKIP, judge("cc", listOf("ee", "dd", "cc", "bb", "aa")))
    }

    @Test fun `a text only found beyond the five newest is added`() {
        val recent = listOf("ee", "dd", "cc", "bb", "aa", "ff")
        assertEquals(Verdict.SKIP, judge("aa", recent))
        assertEquals(Verdict.ADD, judge("ff", recent))
    }

    @Test fun `an unrelated text is added`() {
        assertEquals(Verdict.ADD, judge(key("さようなら"), listOf(key("こんにちは"))))
    }
}

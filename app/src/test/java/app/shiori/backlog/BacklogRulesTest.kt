package app.shiori.backlog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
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
        assertEquals(Verdict.SAME_AS_NEWEST, judge(key("こん にちは"), listOf(key("こんにちは"))))
    }

    @Test fun `text still appearing replaces the newest`() {
        assertEquals(Verdict.UPDATE_NEWEST, judge(key("こんにちは、元気"), listOf(key("こんにち"), key("前"))))
    }

    @Test fun `text fading out is skipped`() {
        assertEquals(Verdict.SKIP, judge(key("こんにち"), listOf(key("こんにちは、元気"))))
    }

    @Test fun `a text equal to one of the five newest is skipped`() {
        assertEquals(Verdict.SKIP, judge("さし", listOf("なに", "たち", "さし", "かき", "あい")))
    }

    @Test fun `a text only found beyond the five newest is added`() {
        val recent = listOf("なに", "たち", "さし", "かき", "あい", "はひ")
        assertEquals(Verdict.SKIP, judge("あい", recent))
        assertEquals(Verdict.ADD, judge("はひ", recent))
    }

    @Test fun `an unrelated text is added`() {
        assertEquals(Verdict.ADD, judge(key("さようなら"), listOf(key("こんにちは"))))
    }

    // Six reads of one cutscene line over a moving background, from the Nova.
    private val misreads = listOf(
        "では巡OS一MOSとの主客分雛作業に入ります",
        "では尾0S一MのSとの主客分離作業に入ります",
        "では水OS一M0Sとの主客分離作業に入ります",
        "では水OS一M0Sとの主容分離作業に入ります",
        "では水OS一M0Sとの主容分難作業に入ります",
        "ぬしかたちぶんなん、さぎょうでは水OS一M0Sとの主容分難作業に入ります",
    )

    @Test fun `misreads of one line are the same line`() {
        for (a in misreads) for (b in misreads) assertTrue("$a / $b", sameLine(a, b))
        assertEquals(Verdict.SAME_AS_NEWEST, judge(misreads[1], listOf(misreads[0], "了解")))
    }

    @Test fun `a short line found whole inside a longer read is the same line`() {
        assertTrue(sameLine("OK良好よ", "良好よ"))
        assertTrue(sameLine("OKI良好よ", "良好よ"))
    }

    @Test fun `short lines one character apart stay apart`() {
        assertFalse(sameLine("一行目です", "二行目です"))
        assertFalse(sameLine("行5です", "行15です"))
    }

    @Test fun `different lines stay apart`() {
        assertFalse(sameLine("了解", "続けて"))
        assertFalse(sameLine("良好よ", "あとリ4野全域の相互りンクが遅れているようです"))
        assertFalse(sameLine("ちょっと待って下さい今正しますから", "あとリ4野全域の相互りンクが遅れているようです"))
        assertFalse(sameLine("了解", "了承"))
        assertEquals(Verdict.ADD, judge(key("続けて"), listOf(key("了解"))))
    }

    @Test fun `a misread of a recent line shown again is skipped`() {
        assertEquals(Verdict.SKIP, judge(misreads[2], listOf("了解", misreads[0])))
    }

    @Test fun `the most read reading wins and a tie keeps the shown one`() {
        assertEquals("b", mostRead(mapOf("a" to 1, "b" to 3, "c" to 2), "a"))
        assertEquals("a", mostRead(mapOf("a" to 2, "b" to 2), "a"))
    }

    @Test fun `edit distances`() {
        assertEquals(2, editDistance("主容分難", "主客分離"))
        assertEquals(0, containedDistance("良好よ", "OKI良好よ"))
        assertEquals(1, containedDistance("良好よ", "OKB好よ"))
    }

    // Reads from the Nova that weren't dialogue, and dialogue with Latin names that must stay.
    @Test fun `emulator menus and status bars are skipped, dialogue with Latin names is kept`() {
        for (t in listOf("5046115%\n319AM!金民", "CaptureGSDump(bugreport\nOnefameofGPUcommand", "RetroAchievements\nStaion2\nPlvSation2"))
            assertEquals(t, Verdict.SKIP, judge(key(t), emptyList()))
        for (t in listOf("略布KOSーMOSです", "開発名称KPーX", "00\nおはようKOS.MOS\n調子はどう", "OK良好よ", "はい"))
            assertEquals(t, Verdict.ADD, judge(key(t), emptyList()))
    }

    // From the Nova: detection kept losing the first line over a bright background, and the partial read won the vote.
    @Test fun `a fuller read replaces the newest and a partial read is skipped`() {
        val whole = key("現在は模擬戦用筐体の為\n出力は定常出力の22%が限界値となっています")
        val part = key("出力は定常出力の22%が限界値となっています")
        assertEquals(Verdict.UPDATE_NEWEST, judge(whole, listOf(part)))
        assertEquals(Verdict.SKIP, judge(part, listOf(whole)))
    }

    // From Project Zohar: the logo and the status bar were read together with the subtitle.
    @Test fun `lines of a pass that aren't mostly Japanese are left out of the text`() {
        assertEquals("おはようKOSMOS\n調子はどう", entryText(listOf("1os", "VECIOR", "おはようKOSMOS", "調子はどう")))
        assertEquals("もしかしたら", entryText(listOf("5944605%", "424AM!笠国", "もしかしたら")))
        assertEquals("でもねKOSMOS", entryText(listOf("でもねKOSMOS")))
    }

    @Test fun `the same lines read in another order are the same line`() {
        val a = key("アレン君\n前回の続き\n前回の続き手順277から始めてちょうだい")
        val b = key("アレン君\n前回の続き手順277から始めてちょうだい\n前回の続き")
        assertTrue(sameLine(a, b))
        assertEquals(Verdict.SAME_AS_NEWEST, judge(key("昨TKOSMOSです"), listOf(key("略新KOSーMOSです"))))
    }

    @Test fun `part of a line read a second time in the same pass is dropped`() {
        assertEquals(
            "アレン君\n前回の続き手順277から始めてちょうだい",
            entryText(listOf("アレン君", "前回の続き手順277から始めてちょうだい", "手順277から始めてちょうだい")),
        )
        assertEquals("はい\nはい、そうです", entryText(listOf("はい", "はい、そうです")))
    }
}

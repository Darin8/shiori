package app.shiori.translate.mnn

import app.shiori.translate.TranslationException
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test

class GemmaOutputTest {
    private val src = "つまり、棚の中身まで覚えてない。"

    private fun rejects(raw: String, source: String = src) {
        try {
            GemmaOutput.check(raw, source)
            fail("expected TranslationException for: $raw")
        } catch (_: TranslationException) {
        }
    }

    @Test fun `a plain translation passes and a label or quotes are stripped`() {
        val plain = "In other words, you don't remember what's on the shelf."
        assertEquals(plain, GemmaOutput.check(plain, src))
        assertEquals("Ah, so it was this one.", GemmaOutput.check("Translation: Ah, so it was this one.", "あー、コレでしたか"))
        assertEquals("That's true.", GemmaOutput.check("  \"That's true.\"\n", "それはたしかに。"))
    }

    @Test fun `empty output is rejected`() {
        rejects("")
        rejects("  \n ")
    }

    @Test fun `an echo of the Japanese is rejected`() {
        rejects(src)
        rejects("つまり、棚の中身まで覚えてないよ。")
        rejects("So つまり、棚の中身まで覚えてない")
    }

    @Test fun `a few kana in a translation are fine`() {
        val out = "He said \"ありがとう\" twice and left the shop quietly."
        assertEquals(out, GemmaOutput.check(out, "彼は二回ありがとうと言って店を出た。"))
    }

    @Test fun `Chinese and Korean output is not an echo`() {
        assertEquals("也就是说,你连架子上放着什么都不记得。", GemmaOutput.check("也就是说,你连架子上放着什么都不记得。", src))
        assertEquals("즉, 선반에 뭐가 있었는지도 기억 못 해.", GemmaOutput.check("즉, 선반에 뭐가 있었는지도 기억 못 해.", src))
    }

    @Test fun `several options are rejected`() {
        rejects("Here are a few options:\n* In other words, you don't remember.\n* So, you don't recall what's there.")
        rejects("1. In other words, you don't remember.\n2. So you don't recall.")
        rejects("Option 1: In other words, you don't remember.")
    }

    @Test fun `a source that is itself a list may produce a list`() {
        assertEquals("- cat\n- dog", GemmaOutput.check("- cat\n- dog", "- 猫\n- 犬"))
    }
}

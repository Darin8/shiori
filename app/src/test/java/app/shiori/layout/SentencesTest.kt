package app.shiori.layout

import org.junit.Assert.assertEquals
import org.junit.Test

class SentencesTest {
    private val text = "「おはよう！」と彼は言った。今日は雨だ……　でも、行こう。\n次の段落です。"

    @Test fun `finds the sentence around a character`() {
        assertEquals("「おはよう！」", Sentences.around(text, 2))
        assertEquals("と彼は言った。", Sentences.around(text, text.indexOf("彼")))
        assertEquals("今日は雨だ……", Sentences.around(text, text.indexOf("雨")))
        assertEquals("でも、行こう。", Sentences.around(text, text.indexOf("行")))
    }

    @Test fun `a line break ends a sentence`() {
        assertEquals("次の段落です。", Sentences.around(text, text.indexOf("段")))
        assertEquals("unterminated", Sentences.around("unterminated", 3))
        assertEquals("", Sentences.around("", 0))
    }

    @Test fun `a run of dots inside a sentence does not end it`() {
        val t = "それは……たしかに"
        assertEquals(t, Sentences.around(t, 0))
        assertEquals(t, Sentences.around(t, t.indexOf("た")))
        assertEquals("『それは……たしかに』", Sentences.around("『それは……たしかに』", 2))
        assertEquals("それは‥‥たしかに。", Sentences.around("それは‥‥たしかに。", 1))
    }

    @Test fun `a run of dots ends a sentence before the end, a line break or whitespace`() {
        assertEquals("そうか……", Sentences.around("そうか……", 0))
        assertEquals("そうか……", Sentences.around("そうか……", 4))
        assertEquals("そうか……。", Sentences.around("そうか……。次は", 0))
        assertEquals("次は", Sentences.around("そうか……。次は", 6))
        assertEquals("待って……", Sentences.around("待って……\n次", 0))
        assertEquals("次", Sentences.around("待って……\n次", 6))
        assertEquals("えっ……", Sentences.around("えっ……　何", 0))
        assertEquals("何", Sentences.around("えっ……　何", 5))
        assertEquals("「そうか……」", Sentences.around("「そうか……」 次", 2))
    }
}

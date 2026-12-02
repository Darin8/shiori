package app.shiori.layout

import org.junit.Assert.assertEquals
import org.junit.Test

class SentencesTest {
    private val text = "「おはよう！」と彼は言った。今日は雨だ……でも、行こう。\n次の段落です。"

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
}

package app.shiori.book

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderContextTest {
    @Test fun `nothing before gives no context`() {
        assertEquals("", ReaderContext.forSentence("", "", 0))
        assertEquals("", ReaderContext.forSentence("  \n", "一文目。二文目。", 0))
        assertEquals("", ReaderContext.forSelection(""))
    }

    @Test fun `short text is kept whole and trimmed`() {
        assertEquals("前の段落。", ReaderContext.forSelection("  前の段落。\n"))
    }

    @Test fun `the paragraph's text before the sentence follows the earlier blocks`() {
        val ctx = ReaderContext.forSentence("前の段落です。", "一文目。二文目。三文目。", 4)
        assertEquals("前の段落です。\n一文目。", ctx)
    }

    @Test fun `a sentence at the start of its paragraph adds nothing from it`() {
        assertEquals("前の段落です。", ReaderContext.forSentence("前の段落です。", "一文目。", 0))
    }

    @Test fun `is capped at 200 characters and starts at a sentence boundary`() {
        val before = "あ".repeat(150) + "。" + "い".repeat(150) + "。"
        // The last 200 characters begin inside the あ run; the first boundary in them is after its closing 。.
        assertEquals("い".repeat(150) + "。", ReaderContext.forSelection(before))
        assertTrue(ReaderContext.forSelection(before).length <= ReaderContext.MAX_CONTEXT)
    }

    @Test fun `starts after the first boundary in the window`() {
        val before = "あ".repeat(250) + "。" + "最初の文。次の文です。"
        assertEquals("最初の文。次の文です。", ReaderContext.forSelection(before))
    }

    @Test fun `a closing quote after the terminal belongs to the sentence before`() {
        val before = "い".repeat(250) + "ね？』" + "『次です』"
        assertEquals("『次です』", ReaderContext.forSelection(before))
    }

    @Test fun `a line break is a boundary`() {
        val before = "あ".repeat(250) + "行の途中\n新しい行です"
        assertEquals("新しい行です", ReaderContext.forSelection(before))
    }

    @Test fun `with no boundary in the window the last 200 characters are kept`() {
        val ctx = ReaderContext.forSelection("あ".repeat(500))
        assertEquals("あ".repeat(200), ctx)
    }

    @Test fun `a pause inside a sentence is not a boundary for the context`() {
        assertEquals("次の文です", ReaderContext.forSelection("あ".repeat(300) + "それは……たしかに。次の文です"))
    }

    @Test fun `a pause before a line break or a space is a boundary for the context`() {
        assertEquals("次の文", ReaderContext.forSelection("う".repeat(300) + "そうか……\n次の文"))
        assertEquals("次の文", ReaderContext.forSelection("う".repeat(300) + "そうか……　次の文"))
    }
}

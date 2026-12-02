package app.shiori.layout

import app.shiori.ocr.Box
import app.shiori.ocr.OcrLine
import org.junit.Assert.assertEquals
import org.junit.Test

class TextBlocksTest {
    private fun line(text: String, l: Float, t: Float, r: Float, b: Float, vertical: Boolean = false) =
        OcrLine(text, Box(l, t, r, b), emptyList(), vertical)

    @Test fun `dialogue box lines join without spaces and the hud stays apart`() {
        val lines = listOf(
            line("HP 120/200", 40f, 20f, 260f, 56f),
            line("ドカンにのってからAを押せば", 568f, 829f, 1057f, 863f),
            line("そのドカンの中に入れます。", 561f, 889f, 986f, 923f),
        )
        val block = TextBlocks.around(lines, 2, frameWidth = 1280)
        assertEquals(listOf(1, 2), block.lineIndices)
        assertEquals("ドカンにのってからAを押せばそのドカンの中に入れます。", block.text)
        // A line with no Japanese is dropped by the source-script filter; around() still returns it alone.
        assertEquals(TextBlock(listOf(0), "HP 120/200"), TextBlocks.around(lines, 0, frameWidth = 1280))
    }

    @Test fun `vertical columns read right to left`() {
        val cols = listOf(
            line("田舎なわけないじゃない?", 506f, 727f, 531f, 960f, vertical = true),
            line("いやいや", 587f, 730f, 608f, 900f, vertical = true),
            line("ウチが住んでるのに", 547f, 732f, 570f, 948f, vertical = true),
        )
        assertEquals("いやいやウチが住んでるのに田舎なわけないじゃない?", TextBlocks.around(cols, 0, frameWidth = 1280).text)
    }

    @Test fun `separate speech blocks stay separate`() {
        val lines = listOf(
            line("今日はいい天気ですね。", 100f, 100f, 500f, 136f),
            line("そうですね。", 100f, 600f, 330f, 636f),
        )
        assertEquals(2, TextBlocks.of(lines, frameWidth = 1280).size)
    }
}

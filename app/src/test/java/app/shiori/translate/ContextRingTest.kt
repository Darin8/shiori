package app.shiori.translate

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ContextRingTest {
    private var now = 1_000_000L
    private val ring = ContextRing { now }

    @Test fun `keeps the last three pairs for the same language pair, oldest first`() {
        listOf("一", "二", "三", "四").forEach { ring.push(it, "t$it", "ja", "en") }
        ring.push("五", "five", "ja", "zh")
        assertEquals(listOf("二", "三", "四"), ring.recent("ja", "en").map { it.source })
    }

    @Test fun `drops old pairs and never includes the text being translated`() {
        ring.push("古い", "old", "ja", "en")
        now += ContextRing.MAX_AGE_MS + 1
        ring.push("新しい", "new", "ja", "en")
        assertEquals(listOf("新しい"), ring.recent("ja", "en").map { it.source })
        assertTrue(ring.recent("ja", "en", exclude = "新しい").isEmpty())
    }

    @Test fun `char budget skips an oversized pair but keeps the rest`() {
        ring.push("短い", "short", "ja", "en")
        ring.push("長".repeat(700), "long", "ja", "en")
        ring.push("次", "next", "ja", "en")
        assertEquals(listOf("短い", "次"), ring.recent("ja", "en").map { it.source })
    }

    @Test fun `re-pushing the newest line replaces it and clear empties`() {
        ring.push("同じ", "a", "ja", "en")
        ring.push("同じ", "b", "ja", "en")
        assertEquals(listOf("b"), ring.recent("ja", "en").map { it.translation })
        ring.clear()
        assertTrue(ring.recent("ja", "en").isEmpty())
        assertEquals("", ContextRing.block(emptyList()))
    }
}

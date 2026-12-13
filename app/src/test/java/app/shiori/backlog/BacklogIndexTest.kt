package app.shiori.backlog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BacklogIndexTest {
    @Test fun `entries survive a round trip`() {
        val entries = listOf(
            BacklogEntry(3, "二行\n目\"です\"", 30, 35, true),
            BacklogEntry(2, "こんにちは", 20, 20, false),
        )
        assertEquals(entries, BacklogIndex.decode(BacklogIndex.encode(entries)))
    }

    @Test fun `an empty backlog round trips`() {
        assertEquals(emptyList<BacklogEntry>(), BacklogIndex.decode(BacklogIndex.encode(emptyList())))
    }

    @Test fun `garbage reads as empty`() {
        assertEquals(emptyList<BacklogEntry>(), BacklogIndex.decode("not json"))
        assertEquals(emptyList<BacklogEntry>(), BacklogIndex.decode("{}"))
    }

    @Test fun `entries without an id or text are dropped`() {
        val json = """[{"text":"a"},{"id":1},{"id":2,"text":"ok"}]"""
        assertEquals(listOf(BacklogEntry(2, "ok", 2, 2, false)), BacklogIndex.decode(json))
    }

    @Test fun `the span and clip offsets survive a round trip`() {
        val entries = listOf(
            BacklogEntry(3, "あ", 30, 35, true, true, 500, 2500, 400, 2400),
            BacklogEntry(2, "い", 20, 20, false, true),
        )
        assertEquals(entries, BacklogIndex.decode(BacklogIndex.encode(entries)))
    }

    @Test fun `an index from before spans reads with no span and no offsets`() {
        val json = """[{"id":5,"text":"ok","createdAt":4,"updatedAt":5,"audio":true}]"""
        assertEquals(listOf(BacklogEntry(5, "ok", 4, 5, true)), BacklogIndex.decode(json))
    }

    @Test fun `the existing keys are unchanged`() {
        val json = BacklogIndex.encode(listOf(BacklogEntry(5, "ok", 4, 5, true)))
        listOf("\"id\":5", "\"text\":\"ok\"", "\"createdAt\":4", "\"updatedAt\":5", "\"audio\":true").forEach {
            assertTrue(it, json.contains(it))
        }
    }
}

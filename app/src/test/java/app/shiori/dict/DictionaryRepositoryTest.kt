package app.shiori.dict

import java.io.ByteArrayInputStream
import java.io.InputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class DictionaryRepositoryTest {
    private class FakeStore : DictionaryStore {
        var titles = mutableListOf("A", "B", "C")
        val disabled = mutableSetOf<String>()
        var failWith: Exception? = null
        var imported = 0

        private fun check() { failWith?.let { throw it } }
        override fun dictionaryInfos() = titles.mapIndexed { i, t -> DictInfo(t, null, t !in disabled, i + 1) }
        override fun setEnabled(title: String, enabled: Boolean) { check(); if (enabled) disabled -= title else disabled += title }
        override fun move(title: String, delta: Int) {
            check()
            val i = titles.indexOf(title); val j = i + delta
            if (i < 0 || j !in titles.indices) return
            titles[i] = titles[j].also { titles[j] = titles[i] }
        }
        override fun delete(title: String) { check(); titles.remove(title) }
        override fun import(zip: InputStream): String { check(); imported++; titles += "new"; return "new" }
    }

    private val store = FakeStore()
    private val repo = DictionaryRepository(store, Dispatchers.Unconfined)

    @Test fun `lists dictionaries in order`() = runBlocking {
        assertEquals(listOf("A", "B", "C"), repo.list().map { it.title })
    }

    @Test fun `enable and disable return the new list`() = runBlocking {
        val off = repo.setEnabled("B", false)
        assertNull(off.error)
        assertEquals(listOf(true, false, true), off.infos.map { it.enabled })
        assertEquals(listOf(true, true, true), repo.setEnabled("B", true).infos.map { it.enabled })
    }

    @Test fun `move reorders and delete removes`() = runBlocking {
        assertEquals(listOf("B", "A", "C"), repo.move("A", 1).infos.map { it.title })
        store.titles = mutableListOf("A", "B", "C")
        assertEquals(listOf("A", "C"), repo.delete("B").infos.map { it.title })
        assertEquals(listOf("A", "C"), repo.list().map { it.title })
    }

    @Test fun `a failing action reports a message and still returns the list`() = runBlocking {
        store.failWith = IllegalStateException("disk full")
        val r = repo.delete("A")
        assertNotNull(r.error)
        assertTrue(r.error!!.contains("disk full"))
        assertEquals(3, r.infos.size)
    }

    @Test fun `import reads the opened stream`() = runBlocking {
        val r = repo.import { ByteArrayInputStream(ByteArray(0)) }
        assertNull(r.error)
        assertEquals(1, store.imported)
        assertEquals(4, r.infos.size)
    }

    @Test fun `import of a file that cannot be opened is an error`() = runBlocking {
        val r = repo.import { null }
        assertNotNull(r.error)
        assertEquals(0, store.imported)
    }

    @Test fun `cancellation is not turned into an error message`() {
        store.failWith = CancellationException("stop")
        try {
            runBlocking { repo.setEnabled("A", false) }
            fail("expected cancellation")
        } catch (e: CancellationException) {
            // passes through
        }
    }
}

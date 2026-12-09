package app.shiori.book

import java.io.ByteArrayInputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LibraryRepositoryTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun repo(): LibraryRepository {
        val library = Library(tmp.newFolder("books"))
        return LibraryRepository(library, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), Dispatchers.Unconfined)
    }

    private fun epubStream() = TestEpubs.epub3(tmp.newFile()).inputStream()

    @Test fun `imports a book, lists it and deletes it`() = runBlocking {
        val r = repo()
        val added = r.import { epubStream() }
        assertTrue(added.ok)
        assertTrue(added.message.startsWith("Added"))
        val books = r.books()
        assertEquals(1, books.size)
        assertTrue(r.delete(books[0].id))
        assertEquals(0, r.books().size)
    }

    @Test fun `a file that is not an EPUB is a message, not an exception`() = runBlocking {
        val r = repo()
        val result = r.import { ByteArrayInputStream("not a zip".toByteArray()) }
        assertFalse(result.ok)
        assertTrue(result.message.startsWith("Not a readable EPUB"))
        assertEquals(0, r.books().size)
    }

    @Test fun `a file that cannot be opened is a message`() = runBlocking {
        val result = repo().import { null }
        assertFalse(result.ok)
        assertEquals("Couldn't open that file", result.message)
    }

    @Test fun `deleteInBackground removes the books in the given scope`() = runBlocking {
        val r = repo()
        r.import { epubStream() }
        r.import { epubStream() }
        r.deleteInBackground(r.books().map { it.id }) // Unconfined: runs before returning
        assertEquals(0, r.books().size)
    }
}

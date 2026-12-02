package app.shiori.book

import org.junit.Assert.assertEquals
import org.junit.Test

class ReaderHeadersTest {
    @Test
    fun bookResponsesAllowTheReaderPageOrigin() {
        assertEquals(
            mapOf("Access-Control-Allow-Origin" to "https://appassets.shiori"),
            ReaderActivity.bookHeaders(),
        )
    }
}

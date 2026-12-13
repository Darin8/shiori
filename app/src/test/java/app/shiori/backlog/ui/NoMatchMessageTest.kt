package app.shiori.backlog.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class NoMatchMessageTest {
    @Test fun `without a dictionary the message points to Settings`() {
        assertEquals("No dictionaries installed. Add one in Settings › Dictionaries.", noMatchMessage(hasDictionary = false))
    }

    @Test fun `with a dictionary the message says the word has no entry`() {
        assertEquals("No dictionary entry for this word.", noMatchMessage(hasDictionary = true))
    }
}

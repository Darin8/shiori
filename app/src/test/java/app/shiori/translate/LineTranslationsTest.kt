package app.shiori.translate

import app.shiori.overlay.LineTranslation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class LineTranslationsTest {
    @Test fun successShowsTheText() = runTest {
        assertEquals(LineTranslation.Done("cat"), lineTranslation { TranslationResult("cat", "test", 1) })
    }

    @Test fun failureShowsANote() = runTest {
        assertEquals(LineTranslation.Failed("Translation unavailable"), lineTranslation { error("no server") })
    }

    @Test fun cancellationPassesThrough() = runTest {
        val thrown = try { lineTranslation { throw CancellationException("stop") }; null } catch (e: CancellationException) { e }
        assertNotNull(thrown)
    }
}

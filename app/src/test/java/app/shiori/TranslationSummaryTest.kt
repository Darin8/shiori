package app.shiori

import app.shiori.translate.TranslationSettings
import app.shiori.translate.ui.directionLabel
import org.junit.Assert.assertEquals
import org.junit.Test

class TranslationSummaryTest {
    private val none = TranslationSettings()
    private val server = TranslationSettings(serverUrl = "http://pc:8080", serverModel = "qwen3-4b")

    @Test fun offUntilAServerIsSetUp() {
        assertEquals("Off · no server set up", translationSummary(none))
        assertEquals("Off · no server set up", translationSummary(none.copy(showInPopup = false)))
    }

    @Test fun serverShowsModelAndTarget() {
        assertEquals("qwen3-4b → English", translationSummary(server))
        assertEquals("qwen3-4b → German", translationSummary(server.copy(targetLanguage = "de")))
        assertEquals("Off", translationSummary(server.copy(showInPopup = false)))
    }

    @Test fun directionLabels() {
        assertEquals("Japanese → English", directionLabel("ja-en"))
        assertEquals("English → Korean", directionLabel("en-ko"))
    }
}

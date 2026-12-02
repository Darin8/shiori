package app.shiori

import app.shiori.translate.TranslationSettings
import org.junit.Assert.assertEquals
import org.junit.Test

class TranslationSummaryTest {
    private val none = TranslationSettings()
    private val server = TranslationSettings(serverUrl = "http://pc:8080", serverModel = "qwen3-4b")

    @Test fun phoneModelIsTheNormalPath() {
        assertEquals("Off · no model downloaded yet", translationSummary(none, onPhone = false))
        assertEquals("On this phone → English", translationSummary(none, onPhone = true))
        assertEquals("On this phone → German", translationSummary(none.copy(targetLanguage = "de"), onPhone = true))
        assertEquals("Off", translationSummary(none.copy(showInPopup = false), onPhone = true))
    }

    @Test fun serverOnlyShowsWhenItIsWhatRuns() {
        assertEquals("On this phone → English", translationSummary(server, onPhone = true))
        assertEquals("qwen3-4b → English", translationSummary(server, onPhone = false))
    }

    @Test fun directionLabels() {
        assertEquals("Japanese → English", directionLabel("ja-en"))
        assertEquals("English → Korean", directionLabel("en-ko"))
    }
}

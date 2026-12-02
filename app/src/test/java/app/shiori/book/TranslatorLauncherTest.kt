package app.shiori.book

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TranslatorLauncherTest {
    private val samsung = TextHandler("com.samsung.android.app.interpreter", "com.samsung.android.app.interpreter.translation.view.TranslationActivity")
    private val google = TextHandler("com.google.android.apps.translate", "com.google.android.apps.translate.TranslateActivity")
    private val other = TextHandler("com.example.notes", "com.example.notes.Process")

    @Test fun samsungComesFirst() {
        assertEquals(samsung, chooseTranslator(listOf(other, google, samsung)))
    }

    @Test fun googleWhenNoSamsung() {
        assertEquals(google, chooseTranslator(listOf(other, google)))
    }

    @Test fun noPreferredAppMeansNoDirectChoice() {
        assertNull(chooseTranslator(listOf(other)))
        assertNull(chooseTranslator(emptyList()))
    }

    @Test fun samsungTranslationActivityBeatsItsOtherHandlers() {
        val settings = TextHandler(samsung.packageName, "com.samsung.android.app.interpreter.SettingsActivity")
        assertEquals(samsung, chooseTranslator(listOf(settings, samsung)))
        assertEquals(settings, chooseTranslator(listOf(settings)))
    }
}

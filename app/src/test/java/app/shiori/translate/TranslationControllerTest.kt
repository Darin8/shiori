package app.shiori.translate

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TranslationControllerTest {
    private class FakeEngine(override val id: String) : Translator {
        override val displayName = id
        override val kind = EngineKind.SERVER
        override fun isAvailable() = true
        override fun supports(pair: LanguagePair) = pair.source == "ja"
        override suspend fun translate(request: TranslationRequest) = "[$id] ${request.text}"
    }

    private val prefs = ApplicationProvider.getApplicationContext<Context>()
        .getSharedPreferences("translation-controller-test", Context.MODE_PRIVATE)

    private fun controller(): TranslationController {
        prefs.edit().clear().putString(TranslationSettings.K_MODEL, "old").commit()
        return TranslationController(prefs, CoroutineScope(Dispatchers.Default)) { listOf(FakeEngine(it.serverModel)) }
    }

    @Test fun `a translation started after a settings change uses the new settings`() = runBlocking {
        val c = controller()
        assertEquals("[old] 猫", c.translateText("猫").text)
        prefs.edit().putString(TranslationSettings.K_MODEL, "new").commit()
        assertEquals("new", c.settings.serverModel)
        assertEquals("[new] 犬", c.translateText("犬").text)
    }

    @Test fun `popup setting turns canTranslate off while translation stays available`() = runBlocking {
        val c = controller()
        assertTrue(c.canTranslate())
        prefs.edit().putBoolean(TranslationSettings.K_POPUP, false).commit()
        assertFalse(c.canTranslate())
        assertTrue(c.translationAvailable())
    }
}

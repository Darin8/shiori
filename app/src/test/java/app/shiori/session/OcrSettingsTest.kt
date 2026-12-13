package app.shiori.session

import org.junit.Assert.assertEquals
import org.junit.Test

class OcrSettingsTest {
    @Test
    fun `mode defaults to hotkey for anything unknown`() {
        assertEquals(OcrMode.HOTKEY, OcrMode.fromPref(null))
        assertEquals(OcrMode.HOTKEY, OcrMode.fromPref("nonsense"))
        assertEquals(OcrMode.LIVE, OcrMode.fromPref("live"))
    }
}

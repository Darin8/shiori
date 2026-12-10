package app.shiori.prefs

import org.junit.Assert.assertEquals
import org.junit.Test

/** These strings are stored on users' devices; changing one silently drops their settings. */
class AppPrefsTest {
    @Test fun `the file name and shared keys are unchanged`() {
        assertEquals("retromine", AppPrefs.FILE)
        assertEquals("hotkeyKeys", AppPrefs.HOTKEY_KEYS)
        assertEquals("saveFrames", AppPrefs.SAVE_FRAMES)
        assertEquals("ocrMode", AppPrefs.OCR_MODE)
        assertEquals("liveIntervalSec", AppPrefs.LIVE_INTERVAL_SEC)
        assertEquals("gameAudio", AppPrefs.GAME_AUDIO)
        assertEquals("last_frame_package", AppPrefs.LAST_FRAME_PACKAGE)
        assertEquals("main.mode", AppPrefs.MAIN_MODE)
        assertEquals("dict.history", AppPrefs.DICT_HISTORY)
        assertEquals("reader.settings", AppPrefs.READER_SETTINGS)
        assertEquals("region:com.example.game", AppPrefs.regionKey("com.example.game"))
    }
}

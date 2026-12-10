package app.shiori.prefs

/**
 * The app's one SharedPreferences file and the keys several components share. The strings are stored on users' devices:
 * never change them without a migration. Feature-private keys (`translate.*`) stay next to the feature that owns them.
 */
object AppPrefs {
    /** The app's old name, kept so settings saved under it survive. */
    const val FILE = "retromine"

    /** Hotkey key codes, comma separated. */
    const val HOTKEY_KEYS = "hotkeyKeys"
    const val SAVE_FRAMES = "saveFrames"
    const val OCR_MODE = "ocrMode"
    const val LIVE_INTERVAL_SEC = "liveIntervalSec"
    /** Draw readings above kanji in the game's recognised text. */
    const val FURIGANA_OVERLAY = "furiganaOverlay"
    /** Keep the last 30 seconds of game sound during a session, to put the voice line on cards. */
    const val GAME_AUDIO = "gameAudio"
    /** The package of the last captured game frame, for the region editor and the Settings summary. */
    const val LAST_FRAME_PACKAGE = "last_frame_package"
    /** The top-level destination the app opens on ("read" and "play" predate Settings). */
    const val MAIN_MODE = "main.mode"
    /** Recent dictionary searches, newest first, one per line. */
    const val DICT_HISTORY = "dict.history"
    /** The reader's display settings as JSON. */
    const val READER_SETTINGS = "reader.settings"

    /** Region pref `region:<package>`: boxes "l,t,r,b" joined by ';' in frame pixels (legacy: one box). */
    fun regionKey(pkg: String) = "region:$pkg"
}

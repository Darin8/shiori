package app.shiori.session

/** How OCR is triggered: one pass per hotkey press, or passes back to back while the session runs, acting on new text. */
enum class OcrMode(val pref: String, val label: String) {
    HOTKEY("hotkey", "Hotkey"),
    LIVE("live", "Live");

    companion object {
        fun fromPref(v: String?): OcrMode = entries.firstOrNull { it.pref == v } ?: HOTKEY
    }
}

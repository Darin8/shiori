package app.shiori.capture

/** The latest frame any pass captured (hotkey or live), in memory only; the region editor starts from it. */
class CapturedFrameHolder {
    @Volatile var latest: CapturedFrame? = null
}

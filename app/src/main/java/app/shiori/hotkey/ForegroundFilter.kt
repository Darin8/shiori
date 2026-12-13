package app.shiori.hotkey

/**
 * Decides which window-state events name the real foreground app: not us, not System UI, and the window
 * class must be an Activity (volume panel, shade and consent dialogs are not). Activity checks are cached.
 */
class ForegroundFilter(
    private val ownPackage: String,
    private val isActivity: (pkg: String, className: String) -> Boolean,
) {
    private val cache = HashMap<String, Boolean>()

    fun accept(pkg: String?, className: String?): Boolean {
        if (pkg.isNullOrEmpty() || className.isNullOrEmpty()) return false
        if (pkg == ownPackage || pkg == SYSTEM_UI) return false
        return cache.getOrPut("$pkg/$className") { isActivity(pkg, className) }
    }

    private companion object { const val SYSTEM_UI = "com.android.systemui" }
}

/** Apps a session may read but whose text is not the game's: the mining apps people switch to mid-session, and Settings. */
private val NOT_GAMES = listOf("com.ichi2.anki", "com.android.settings")

/** Whether passes over [pkg] belong in the Backlog. */
fun keepsBacklog(pkg: String?): Boolean = pkg != null && NOT_GAMES.none { pkg == it || pkg.startsWith("$it.") }

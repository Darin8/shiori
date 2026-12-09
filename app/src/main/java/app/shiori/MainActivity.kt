package app.shiori

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffold
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteType
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import app.shiori.anki.AnkiExporter
import app.shiori.anki.AnkiTarget
import app.shiori.anki.CardInput
import app.shiori.dict.LookupResult
import app.shiori.overlay.AddState
import app.shiori.book.LibraryScreen
import app.shiori.book.ReaderActivity
import app.shiori.capture.CaptureService
import app.shiori.capture.FrameFiles
import app.shiori.capture.frameAvailable
import app.shiori.hotkey.HotkeyButtonAction
import app.shiori.hotkey.HotkeyService
import app.shiori.hotkey.hotkeyButtonAction
import app.shiori.overlay.parseRegions
import app.shiori.prefs.AppPrefs
import app.shiori.session.LiveInterval
import app.shiori.session.OcrMode
import app.shiori.translate.TranslationSettings
import app.shiori.ui.LocalContentInsets
import app.shiori.ui.SumiTheme
import app.shiori.ui.focusRing
import app.shiori.ui.windowWidthDp
import com.ichi2.anki.api.AddContentApi
import java.io.File
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Everything the setup screen shows, read in one go from prefs, services and the system. */
data class SetupUi(
    val status: SetupStatus,
    val mode: OcrMode,
    val intervalSeconds: Int,
    val recording: Boolean,
    val regionCount: Int,
    val hasFrame: Boolean,
    val ankiInstalled: Boolean,
    val ankiPermitted: Boolean,
    val saveFrames: Boolean,
    val sessionActive: Boolean,
    val translation: TranslationSettings,
)

/** The top-level destinations: [pref] is what `main.mode` remembers ("read" and "play" predate Settings). */
enum class Dest(val pref: String, val label: String, @DrawableRes val icon: Int, @DrawableRes val filled: Int) {
    Library("read", "Library", R.drawable.ic_auto_stories, R.drawable.ic_auto_stories_filled),
    Dictionary("dictionary", "Dictionary", R.drawable.ic_search, R.drawable.ic_search_filled),
    Play("play", "Play", R.drawable.ic_sports_esports, R.drawable.ic_sports_esports_filled),
    Settings("settings", "Settings", R.drawable.ic_settings, R.drawable.ic_settings_filled);

    companion object {
        fun fromPref(v: String?): Dest = entries.firstOrNull { it.pref == v } ?: Library
    }
}

/** Single activity: Library, Dictionary, Play and Settings behind a navigation bar (narrow windows) or rail (wide ones). */
class MainActivity : ComponentActivity() {
    private val container by lazy { application.container }
    private val prefs: SharedPreferences get() = container.prefs
    @Volatile private var pendingConsent = false
    @Volatile private var dictTitles: List<String> = emptyList()
    /** Whether a saved frame exists on disk; null until the first background listing. */
    @Volatile private var savedFrames: Boolean? = null

    private var ui by mutableStateOf<SetupUi?>(null)
    /** Bumped to make the dictionary page reload (on resume). */
    private var dictReload by mutableIntStateOf(0)
    /** Number of imported dictionaries, for the Settings summary. */
    private var dictCount by mutableIntStateOf(0)
    private var dest by mutableStateOf(Dest.Library)
    /** Set when the Dictionary tab is opened from the navigation: its search field takes focus once. */
    private var dictFocus by mutableStateOf(false)
    /** Bumped on resume so the shelf picks up reading progress. */
    private var shelfReload by mutableIntStateOf(0)

    private val prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> runOnUiThread { refresh() } }

    private val consent = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val data = r.data
        if (r.resultCode == RESULT_OK && data != null) {
            CaptureService.start(this, r.resultCode, data)
            window.decorView.postDelayed({ refresh() }, 500)
        }
    }
    private val permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { refresh() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        dest = Dest.fromPref(prefs.getString(AppPrefs.MAIN_MODE, null))
        handleIntent(intent)
        // A recommended dictionary finished importing (possibly while Settings was closed): reload dictionary state
        // for the Settings summary, the Play checklist and the Dictionary tab.
        lifecycleScope.launch {
            container.downloads.imports.collect { refreshDictionaries(); dictReload++ }
        }
        setContent { SumiTheme { ui?.let { Root(it) } } }
        val notificationsGranted =
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        if (!notificationsGranted) permissions.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS))
        refresh()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
        if (intent.getBooleanExtra(EXTRA_REQUEST_CONSENT, false)) pendingConsent = true
    }

    /** Asking for screen capture, or tapping the session notification, opens Play. */
    private fun handleIntent(intent: Intent) {
        if (intent.getBooleanExtra(EXTRA_REQUEST_CONSENT, false) || intent.getBooleanExtra(EXTRA_OPEN_PLAY, false)) {
            intent.removeExtra(EXTRA_OPEN_PLAY)
            select(Dest.Play)
        }
    }

    private fun select(d: Dest) {
        dest = d
        prefs.edit().putString(AppPrefs.MAIN_MODE, d.pref).apply()
    }

    override fun onResume() {
        super.onResume()
        refreshDictionaries()
        container.glossIndexer.start()
        refreshSavedFrames()
        dictReload++
        shelfReload++
        prefs.registerOnSharedPreferenceChangeListener(prefsListener)
        refresh()
        if (pendingConsent || intent.getBooleanExtra(EXTRA_REQUEST_CONSENT, false)) {
            pendingConsent = false
            intent.removeExtra(EXTRA_REQUEST_CONSENT)
            requestConsent()
        }
    }

    override fun onPause() {
        prefs.unregisterOnSharedPreferenceChangeListener(prefsListener)
        HotkeyService.recording = false
        super.onPause()
    }

    private fun refresh() {
        if (isDestroyed) return
        ui = snapshot()
    }

    private fun snapshot(): SetupUi {
        val keys = prefs.getString(AppPrefs.HOTKEY_KEYS, null)
            ?.split(',')
            ?.mapNotNull { it.trim().toIntOrNull() }
            ?.toSet()
            ?: emptySet()
        val mem = container.captureFrames.latest
        val pkg = mem?.pkg ?: prefs.getString(AppPrefs.LAST_FRAME_PACKAGE, null)
        return SetupUi(
            status = SetupStatus(hotkeyService = accessibilityEnabled(), hotkeyKeys = keys, dictionaries = dictTitles),
            mode = OcrMode.fromPref(prefs.getString(AppPrefs.OCR_MODE, null)),
            intervalSeconds = LiveInterval.fromPref(prefs.getInt(AppPrefs.LIVE_INTERVAL_SEC, LiveInterval.DEFAULT)),
            recording = HotkeyService.recording && HotkeyService.instance != null,
            regionCount = if (pkg == null) 0 else parseRegions(prefs.getString(AppPrefs.regionKey(pkg), null)).size,
            hasFrame = pkg != null && frameAvailable(mem != null, savedFrames),
            ankiInstalled = AddContentApi.getAnkiDroidPackageName(this) != null,
            ankiPermitted = checkSelfPermission(AnkiExporter.PERMISSION) == PackageManager.PERMISSION_GRANTED,
            saveFrames = prefs.getBoolean(AppPrefs.SAVE_FRAMES, true),
            sessionActive = CaptureService.instance?.hasProjection == true,
            translation = TranslationSettings.load(prefs),
        )
    }

    private fun accessibilityEnabled(): Boolean {
        val enabled = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
        val ours = "$packageName/.hotkey.HotkeyService"
        val full = "$packageName/${HotkeyService::class.java.name}"
        return enabled.split(':').any { it == ours || it == full }
    }

    private fun refreshSavedFrames() {
        Thread {
            val any = FrameFiles.any(File(getExternalFilesDir(null), "frames"))
            val changed = savedFrames != any
            savedFrames = any
            if (changed) runOnUiThread { refresh() }
        }.start()
    }

    private fun refreshDictionaries() {
        Thread {
            val infos = container.dictionaryDb.dictionaryInfos()
            dictTitles = infos.filter { it.enabled }.map { it.title }
            runOnUiThread { dictCount = infos.size; refresh() }
        }.start()
    }

    private fun requestConsent() {
        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        consent.launch(mpm.createScreenCaptureIntent())
    }

    private fun openRegions() = startActivity(Intent(this, RegionActivity::class.java))

    // --- UI -----------------------------------------------------------------------------------------------------

    private val versionName: String by lazy {
        try { packageManager.getPackageInfo(packageName, 0).versionName ?: "" } catch (e: Exception) { "" }
    }

    @Composable
    private fun Root(s: SetupUi) {
        var settingsPage by rememberSaveable { mutableStateOf<SettingsPage?>(null) }
        val wide = windowWidthDp() >= 600
        // The bar or rail covers its own edge; screens inset for the rest.
        val insets = WindowInsets.safeDrawing.only(
            if (wide) WindowInsetsSides.Top + WindowInsetsSides.End + WindowInsetsSides.Bottom
            else WindowInsetsSides.Top + WindowInsetsSides.Horizontal,
        )
        val navShape = MaterialTheme.shapes.large
        val play = PlayActions(
            onStart = ::requestConsent,
            onStop = {
                CaptureService.stop(this)
                window.decorView.postDelayed({ refresh() }, 300)
            },
            onSetRegion = ::openRegions, // closes itself when there is no frame yet
            onMode = { m -> if (m != s.mode) prefs.edit().putString(AppPrefs.OCR_MODE, m.pref).apply() },
            onInterval = { v -> if (v != s.intervalSeconds) prefs.edit().putInt(AppPrefs.LIVE_INTERVAL_SEC, v).apply() },
            onHotkey = ::onHotkey,
            onAllowAccessibility = { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) },
            onAddDictionary = {
                settingsPage = SettingsPage.Dictionaries
                select(Dest.Settings)
            },
        )
        val host = SettingsHost(
            db = { container.dictionaryDb },
            downloads = container.downloads,
            dictReload = dictReload,
            onDictChanged = { refreshDictionaries() },
            onAnki = ::onAnki,
            translate = { line -> withContext(Dispatchers.IO) { container.translation.translateText(line).text } },
            saveTranslation = { it.save(prefs) },
            setSaveFrames = { on -> prefs.edit().putBoolean(AppPrefs.SAVE_FRAMES, on).apply() },
            versionName = versionName,
        )
        val dictionary = remember {
            DictionaryHost(
                search = { q, english, cancelled -> container.dictSearch.search(q, english, cancelled = cancelled) },
                describe = { container.dictSearch.describe(it) },
                entryResults = { e, r -> container.dictSearch.entryResults(e, r) },
                enabledCount = { container.dictionaryDb.enabledDictionaries().size },
                indexPercent = container.glossIndexer.percent,
                startIndex = { container.glossIndexer.start() },
                loadHistory = { prefs.getString(AppPrefs.DICT_HISTORY, null)?.split('\n')?.filter { it.isNotEmpty() } ?: emptyList() },
                saveHistory = { prefs.edit().putString(AppPrefs.DICT_HISTORY, it.joinToString("\n")).apply() },
                ankiState = ::ankiState,
                ankiAdd = ::ankiAdd,
                onAddDictionary = {
                    settingsPage = SettingsPage.Dictionaries
                    select(Dest.Settings)
                },
            )
        }
        CompositionLocalProvider(LocalContentInsets provides insets) {
            NavigationSuiteScaffold(
                navigationSuiteItems = {
                    Dest.entries.forEach { d ->
                        val selected = d == dest
                        item(
                            selected = selected,
                            onClick = {
                                if (d == Dest.Dictionary && dest != d) dictFocus = true
                                select(d)
                            },
                            icon = { Icon(painterResource(if (selected) d.filled else d.icon), contentDescription = null) },
                            label = { Text(d.label) },
                            modifier = Modifier.focusRing(navShape),
                        )
                    }
                },
                layoutType = if (wide) NavigationSuiteType.NavigationRail else NavigationSuiteType.NavigationBar,
            ) {
                when (dest) {
                    Dest.Library -> LibraryScreen(library = { container.library }, reloadKey = shelfReload) {
                        ReaderActivity.open(this@MainActivity, it.id)
                    }
                    Dest.Dictionary -> DictionaryScreen(dictionary, dictFocus) { dictFocus = false }
                    Dest.Play -> PlayScreen(s, play)
                    Dest.Settings -> SettingsScreen(s, dictCount, host, settingsPage) { settingsPage = it }
                }
            }
        }
    }

    private fun onHotkey() {
        when (hotkeyButtonAction(HotkeyService.recording, HotkeyService.instance != null)) {
            HotkeyButtonAction.OPEN_ACCESSIBILITY -> startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            HotkeyButtonAction.START_RECORDING -> HotkeyService.recording = true
            HotkeyButtonAction.CANCEL_RECORDING -> HotkeyService.recording = false
        }
        refresh()
    }

    /** Add-button state for a dictionary entry (blocking; off the main thread): AnkiDroid's target and a duplicate check. */
    private fun ankiState(r: LookupResult): Pair<AddState, String?> = when (val t = container.exporter.target()) {
        is AnkiTarget.Unavailable -> AddState.UNAVAILABLE to t.label
        is AnkiTarget.Ok -> (if (container.exporter.isDuplicate(t, r.entry.expression)) AddState.DUPLICATE else AddState.READY) to null
    }

    /** Adds a dictionary entry to Anki without sentence or picture (blocking; off the main thread). */
    private fun ankiAdd(r: LookupResult): Boolean = when (val t = container.exporter.target()) {
        is AnkiTarget.Unavailable -> false
        is AnkiTarget.Ok -> container.exporter.add(t, CardInput(r, "", 0, ""), null) != null
    }

    /** Install AnkiDroid, or ask for access to it. */
    private fun onAnki() {
        val s = ui ?: return
        if (!s.ankiInstalled) {
            try { startActivity(container.exporter.installIntent()) } catch (e: Exception) {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://f-droid.org/packages/com.ichi2.anki/")))
            }
        } else permissions.launch(container.exporter.requestPermissionIntent())
    }

    companion object {
        const val EXTRA_REQUEST_CONSENT = "request_consent"
        /** Set by the session notification: open on Play. */
        const val EXTRA_OPEN_PLAY = "open_play"
    }
}

/** Live reads only inside regions, so it cannot start without one. */
internal fun needsRegionForLive(mode: OcrMode, regionCount: Int): Boolean = mode == OcrMode.LIVE && regionCount == 0

/**
 * The Translate lines row's summary: whether the server (the only engine inside Shiori) is set up, and whether the
 * popup shows a translation.
 */
internal fun translationSummary(t: TranslationSettings): String = when {
    !t.serverConfigured -> "Off · no server set up"
    !t.showInPopup -> "Off"
    else -> "${t.serverModel} → ${languageName(t.targetLanguage)}"
}

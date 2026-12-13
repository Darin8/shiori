package app.shiori

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.widget.Toast
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.util.Log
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import app.shiori.anki.AnkiAddFlow
import app.shiori.anki.AnkiExporter
import app.shiori.backlog.BacklogActivity
import app.shiori.dict.ui.DictionaryHost
import app.shiori.dict.ui.DictionaryScreen
import app.shiori.overlay.RegionActivity
import app.shiori.play.PlayActions
import app.shiori.play.PlayScreen
import app.shiori.play.SetupStatus
import app.shiori.settings.SettingsHost
import app.shiori.settings.SettingsPage
import app.shiori.settings.SettingsScreen
import app.shiori.translate.ui.languageName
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
import app.shiori.ui.WindowBreakpoints
import app.shiori.ui.windowWidthDp
import com.ichi2.anki.api.AddContentApi
import java.io.File
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Everything the setup screen shows, read in one go from prefs, services and the system. */
data class SetupUi(
    val status: SetupStatus,
    val mode: OcrMode,
    val intervalSeconds: Int,
    val furigana: Boolean,
    val gameAudio: Boolean,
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
    private val anki by lazy { AnkiAddFlow(container.exporter) }
    @Volatile private var pendingConsent = false
    @Volatile private var dictTitles: List<String> = emptyList()
    /** Whether a saved frame exists on disk; null until the first background listing. */
    @Volatile private var savedFrames: Boolean? = null

    private var ui by mutableStateOf<SetupUi?>(null)
    private var dictReload by mutableIntStateOf(0)
    private var dictCount by mutableIntStateOf(0)
    private var dest by mutableStateOf(Dest.Library)
    /** Set when the Dictionary tab is opened from the navigation: its search field takes focus once. */
    private var dictFocus by mutableStateOf(false)
    private var shelfReload by mutableIntStateOf(0)
    /** A Settings page another component asked for; the screen takes it once. */
    private var requestedSettingsPage by mutableStateOf<SettingsPage?>(null)

    private val prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> runOnUiThread { refresh() } }

    private val consent = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val data = r.data
        if (r.resultCode == RESULT_OK && data != null) {
            CaptureService.start(this, r.resultCode, data)
            window.decorView.postDelayed({ refresh() }, 500)
        }
    }
    private val permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { refresh() }
    private val recordAudio = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        prefs.edit().putBoolean(AppPrefs.GAME_AUDIO, granted).apply()
        if (!granted) {
            Toast.makeText(this, "Recording game audio needs the microphone permission. Allow it in the app's settings.", Toast.LENGTH_LONG).show()
        }
        refresh()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        dest = Dest.fromPref(prefs.getString(AppPrefs.MAIN_MODE, null))
        handleIntent(intent)
        // A recommended dictionary finished importing (possibly while Settings was closed).
        lifecycleScope.launch {
            container.downloads.imports.collect { refreshDictionaries(); dictReload++ }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) { HotkeyService.recordingChanges.collect { refresh() } }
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
        if (intent.getBooleanExtra(EXTRA_OPEN_DICTIONARIES, false)) {
            intent.removeExtra(EXTRA_OPEN_DICTIONARIES)
            requestedSettingsPage = SettingsPage.Dictionaries
            select(Dest.Settings)
        }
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
        anki.invalidate() // AnkiDroid may have been installed or allowed meanwhile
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
            furigana = prefs.getBoolean(AppPrefs.FURIGANA_OVERLAY, false),
            gameAudio = prefs.getBoolean(AppPrefs.GAME_AUDIO, false) && hasRecordAudio(),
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
        val dir = File(getExternalFilesDir(null), "frames")
        lifecycleScope.launch {
            val any = try {
                withContext(Dispatchers.IO) { FrameFiles.any(dir) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(LOG_TAG, "listing saved frames failed", e)
                return@launch
            }
            val changed = savedFrames != any
            savedFrames = any
            if (changed) refresh()
        }
    }

    private fun refreshDictionaries() {
        lifecycleScope.launch {
            val infos = try {
                container.dictionaries.list()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(LOG_TAG, "listing dictionaries failed", e)
                return@launch
            }
            dictTitles = infos.filter { it.enabled }.map { it.title }
            dictCount = infos.size
            refresh()
        }
    }

    private fun requestConsent() {
        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        consent.launch(mpm.createScreenCaptureIntent())
    }

    private fun openRegions() = startActivity(Intent(this, RegionActivity::class.java))

    private val versionName: String by lazy {
        try { packageManager.getPackageInfo(packageName, 0).versionName ?: "" } catch (e: Exception) { "" }
    }

    @Composable
    private fun Root(s: SetupUi) {
        var settingsPage by rememberSaveable { mutableStateOf<SettingsPage?>(null) }
        LaunchedEffect(requestedSettingsPage) {
            requestedSettingsPage?.let {
                settingsPage = it
                requestedSettingsPage = null
            }
        }
        val wide = windowWidthDp() >= WindowBreakpoints.COMPACT_MAX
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
            onFurigana = { on -> prefs.edit().putBoolean(AppPrefs.FURIGANA_OVERLAY, on).apply() },
            onGameAudio = ::onGameAudio,
            onHotkey = ::onHotkey,
            onAllowAccessibility = { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) },
            onAddDictionary = {
                settingsPage = SettingsPage.Dictionaries
                select(Dest.Settings)
            },
            onBacklog = { BacklogActivity.open(this) },
        )
        val backlogCount by container.backlog.entries.collectAsStateWithLifecycle()
        val host = SettingsHost(
            dictionaries = container.dictionaries,
            downloads = container.downloads,
            audio = container.wordAudio,
            known = container.knownWords,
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
                entryResults = { e, r, i -> container.dictSearch.entryResults(e, r, i) },
                kanji = { container.kanjiLookup.section(it) },
                enabledCount = { container.dictionaryDb.enabledDictionaries().size },
                indexPercent = container.glossIndexer.percent,
                startIndex = { container.glossIndexer.start() },
                loadHistory = { prefs.getString(AppPrefs.DICT_HISTORY, null)?.split('\n')?.filter { it.isNotEmpty() } ?: emptyList() },
                saveHistory = { prefs.edit().putString(AppPrefs.DICT_HISTORY, it.joinToString("\n")).apply() },
                ankiState = anki::state,
                ankiAdd = { r -> anki.add(r, "", 0, null) },
                audio = container.wordAudio,
                known = container.knownWords,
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
                    Dest.Library -> LibraryScreen(library = container.libraryRepository, reloadKey = shelfReload) {
                        ReaderActivity.open(this@MainActivity, it.id)
                    }
                    Dest.Dictionary -> DictionaryScreen(dictionary, dictFocus) { dictFocus = false }
                    Dest.Play -> PlayScreen(s, play, backlogCount.size)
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

    private fun hasRecordAudio() = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    private fun onGameAudio(on: Boolean) {
        if (on && !hasRecordAudio()) recordAudio.launch(Manifest.permission.RECORD_AUDIO)
        else prefs.edit().putBoolean(AppPrefs.GAME_AUDIO, on).apply()
    }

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
        /** Set by the lookup over other apps: open Settings › Dictionaries. */
        const val EXTRA_OPEN_DICTIONARIES = "open_dictionaries"
    }
}

/** Live reads only inside regions, so it cannot start without one. */

/**
 * The Translate lines row's summary: whether the server (the only engine inside Shiori) is set up, and whether the
 * popup shows a translation.
 */
internal fun translationSummary(t: TranslationSettings): String = when {
    !t.serverConfigured -> "Off · no server set up"
    !t.showInPopup -> "Off"
    else -> "${t.serverModel} → ${languageName(t.targetLanguage)}"
}

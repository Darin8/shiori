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
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.shiori.anki.AnkiExporter
import app.shiori.book.LibraryPanel
import app.shiori.book.ReaderActivity
import app.shiori.capture.CaptureService
import app.shiori.capture.FrameFiles
import app.shiori.capture.frameAvailable
import app.shiori.hotkey.HotkeyButtonAction
import app.shiori.hotkey.HotkeyService
import app.shiori.hotkey.hotkeyButtonAction
import app.shiori.hotkey.keysLabel
import app.shiori.overlay.parseRegions
import app.shiori.overlay.regionLabel
import app.shiori.session.LiveInterval
import app.shiori.session.OcrMode
import app.shiori.translate.TranslationSettings
import app.shiori.translate.OfflineModels
import app.shiori.translate.mnn.GemmaE2BEngine
import app.shiori.translate.mnn.HyMt2Engine
import app.shiori.ui.Hairline
import app.shiori.ui.SettingRow
import app.shiori.ui.Sumi
import app.shiori.ui.SumiButton
import app.shiori.ui.SumiC
import app.shiori.ui.SumiSegmented
import app.shiori.ui.SumiStyle
import app.shiori.ui.SumiSwitch
import app.shiori.ui.SumiTheme
import app.shiori.ui.sumiClickable
import com.ichi2.anki.api.AddContentApi
import java.io.File
import kotlinx.coroutines.Dispatchers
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

/** Setup screen: settings on the left, dictionary manager on the right (one column when narrow). */
class MainActivity : ComponentActivity() {
    private val app get() = application as ShioriApp
    private val prefs: SharedPreferences get() = app.prefs
    @Volatile private var pendingConsent = false
    @Volatile private var dictTitles: List<String> = emptyList()
    /** Whether a saved frame exists on disk; null until the first background listing. */
    @Volatile private var savedFrames: Boolean? = null

    private var ui by mutableStateOf<SetupUi?>(null)
    /** Bumped to make the dictionary panel reload (on resume). */
    private var dictReload by mutableIntStateOf(0)
    private var editingTranslation by mutableStateOf(false)
    /** "play" (game OCR setup) or "read" (book shelf). Remembered across launches. */
    private var mode by mutableStateOf("play")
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
        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Sumi.INK))
        mode = prefs.getString(PREF_MODE, null) ?: "play"
        setContent { SumiTheme { ui?.let { SetupScreen(it) } } }
        val notificationsGranted =
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        if (!notificationsGranted) permissions.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS))
        refresh()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra(EXTRA_REQUEST_CONSENT, false)) pendingConsent = true
    }

    override fun onResume() {
        super.onResume()
        refreshDictionaries()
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
        val keys = prefs.getString(HotkeyService.PREF_KEYS, null)
            ?.split(',')
            ?.mapNotNull { it.trim().toIntOrNull() }
            ?.toSet()
            ?: emptySet()
        val mem = app.latestFrame
        val pkg = mem?.pkg ?: prefs.getString("last_frame_package", null)
        return SetupUi(
            status = SetupStatus(hotkeyService = accessibilityEnabled(), hotkeyKeys = keys, dictionaries = dictTitles),
            mode = OcrMode.fromPref(prefs.getString(LiveInterval.PREF_MODE, null)),
            intervalSeconds = LiveInterval.fromPref(prefs.getInt(LiveInterval.PREF_SECONDS, LiveInterval.DEFAULT)),
            recording = HotkeyService.recording && HotkeyService.instance != null,
            regionCount = if (pkg == null) 0 else parseRegions(prefs.getString("region:$pkg", null)).size,
            hasFrame = pkg != null && frameAvailable(mem != null, savedFrames),
            ankiInstalled = AddContentApi.getAnkiDroidPackageName(this) != null,
            ankiPermitted = checkSelfPermission(AnkiExporter.PERMISSION) == PackageManager.PERMISSION_GRANTED,
            saveFrames = prefs.getBoolean(HotkeyService.PREF_SAVE_FRAMES, true),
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
            dictTitles = app.dictionaryDb.enabledDictionaries()
            runOnUiThread { refresh() }
        }.start()
    }

    private fun requestConsent() {
        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        consent.launch(mpm.createScreenCaptureIntent())
    }

    private fun openRegions() = startActivity(Intent(this, RegionActivity::class.java))

    // --- UI -----------------------------------------------------------------------------------------------------

    @Composable
    private fun SetupScreen(s: SetupUi) {
        BoxWithConstraints(
            Modifier
                .fillMaxSize()
                .background(SumiC.ink)
                .windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout)),
        ) {
            val wide = maxWidth >= 600.dp && maxWidth > maxHeight
            val reading = mode == "read"
            val header: @Composable () -> Unit = {
                Row(Modifier.fillMaxWidth().padding(bottom = if (wide) 8.dp else 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Shiori", style = SumiC.style(22.sp, weight = FontWeight.SemiBold), modifier = Modifier.weight(1f))
                    SumiSegmented(listOf("Play", "Read"), if (reading) 1 else 0) { i ->
                        mode = if (i == 1) "read" else "play"
                        prefs.edit().putString(PREF_MODE, mode).apply()
                    }
                }
            }
            val dictionaries: @Composable (Modifier, Boolean) -> Unit = { m, scrollable ->
                DictionaryPanel(
                    db = { app.dictionaryDb },
                    modifier = m,
                    scrollable = scrollable,
                    reloadKey = dictReload,
                    onChanged = { refreshDictionaries() },
                )
            }
            val shelf: @Composable (Modifier) -> Unit = { m ->
                LibraryPanel(library = { app.library }, modifier = m, reloadKey = shelfReload) { ReaderActivity.open(this@MainActivity, it.id) }
            }
            if (wide) {
                Row(Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 16.dp)) {
                    Column(Modifier.weight(if (reading) 1.4f else 1f).fillMaxHeight()) {
                        header()
                        if (reading) {
                            shelf(Modifier.weight(1f).fillMaxWidth())
                        } else {
                            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) { Settings(s) }
                            SessionButton(s, Modifier.padding(top = 12.dp).height(52.dp))
                        }
                    }
                    Spacer(Modifier.width(14.dp))
                    dictionaries(Modifier.weight(if (reading) 1f else 1.2f).fillMaxHeight(), true)
                }
            } else if (reading) {
                // The shelf scrolls itself; dictionaries are managed on the Play tab on narrow screens.
                Column(Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 20.dp)) {
                    header()
                    shelf(Modifier.weight(1f).fillMaxWidth())
                }
            } else {
                Column(Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 20.dp)) {
                    Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                        header()
                        Settings(s)
                        dictionaries(Modifier.fillMaxWidth().padding(top = 20.dp), false)
                    }
                    SessionButton(s, Modifier.padding(top = 12.dp).height(56.dp))
                }
            }
        }
        if (editingTranslation) {
            val states by app.offlineModels.states.collectAsState()
            TranslationDialog(
                initial = s.translation,
                models = { target -> offlineModelsUi(target, states) },
                onDownload = app.offlineModels::download,
                onCancel = app.offlineModels::cancel,
                onDelete = app.offlineModels::delete,
                translate = { line -> withContext(Dispatchers.IO) { app.translateText(line).text } },
                onSave = { it.save(prefs) },
                onDismiss = { editingTranslation = false },
            )
        }
    }

    /** The settings rows, hairlines between them. */
    @Composable
    private fun Settings(s: SetupUi) {
        val rows = buildList<@Composable () -> Unit> {
            add {
                SettingRow("OCR") {
                    SumiSegmented(OcrMode.entries.map { it.label }, OcrMode.entries.indexOf(s.mode)) { i ->
                        val m = OcrMode.entries[i]
                        if (m != s.mode) prefs.edit().putString(LiveInterval.PREF_MODE, m.pref).apply()
                    }
                }
            }
            if (s.mode == OcrMode.LIVE) add {
                SettingRow("Interval") {
                    SumiSegmented(LiveInterval.choices.map { "$it s" }, LiveInterval.choices.indexOf(s.intervalSeconds), outlined = true, itemWidth = 44.dp) { i ->
                        val v = LiveInterval.choices[i]
                        if (v != s.intervalSeconds) prefs.edit().putInt(LiveInterval.PREF_SECONDS, v).apply()
                    }
                }
            }
            add { HotkeyRow(s) }
            add {
                SettingRow("OCR region") {
                    SumiButton(
                        regionLabel(s.regionCount),
                        enabled = s.hasFrame,
                        style = if (needsRegionForLive(s.mode, s.regionCount)) SumiStyle.ACCENT_OUTLINE else SumiStyle.OUTLINED,
                        onClick = ::openRegions,
                    )
                }
            }
            addAll(permissionRows(s))
            add {
                SettingRow("Save frames") {
                    SumiSwitch(s.saveFrames, { on -> prefs.edit().putBoolean(HotkeyService.PREF_SAVE_FRAMES, on).apply() })
                }
            }
            add {
                val states by app.offlineModels.states.collectAsState()
                val onPhone = offlineModelsUi(s.translation.targetLanguage, states).let { m ->
                    (m.supported && m.needed.isNotEmpty() && m.needed.all { states[it] == OfflineModels.State.Installed }) ||
                        (m.llmSupported && m.llmState == OfflineModels.State.Installed) ||
                        (m.gemmaSupported && m.gemmaState == OfflineModels.State.Installed)
                }
                val ready = onPhone || s.translation.serverConfigured
                SettingRow("Translate lines", summary = translationSummary(s.translation, onPhone)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        SumiButton(if (ready) "Edit" else "Set up") { editingTranslation = true }
                        if (ready) {
                            Spacer(Modifier.width(6.dp))
                            SumiSwitch(s.translation.showInPopup, { on -> s.translation.copy(showInPopup = on).save(prefs) })
                        }
                    }
                }
            }
        }
        rows.forEachIndexed { i, row ->
            row()
            if (i < rows.size - 1) Hairline()
        }
    }

    @Composable
    private fun HotkeyRow(s: SetupUi) {
        SettingRow("Hotkey") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (s.status.hotkeyKeys.isNotEmpty()) {
                    Text(
                        keysLabel(s.status.hotkeyKeys),
                        style = SumiC.style(14.sp),
                        modifier = Modifier
                            .background(SumiC.control, RoundedCornerShape(6.dp))
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                    Spacer(Modifier.width(10.dp))
                }
                SumiButton(if (s.recording) "…" else "Set") {
                    when (hotkeyButtonAction(HotkeyService.recording, HotkeyService.instance != null)) {
                        HotkeyButtonAction.OPEN_ACCESSIBILITY -> startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                        HotkeyButtonAction.START_RECORDING -> HotkeyService.recording = true
                        HotkeyButtonAction.CANCEL_RECORDING -> HotkeyService.recording = false
                    }
                    refresh()
                }
            }
        }
    }

    /** Missing permissions each get a row with their action; otherwise one summary row. */
    private fun permissionRows(s: SetupUi): List<@Composable () -> Unit> {
        val out = ArrayList<@Composable () -> Unit>()
        if (!s.status.hotkeyService) out.add {
            SettingRow("Accessibility") {
                SumiButton("Allow") { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
            }
        }
        if (!s.ankiInstalled || !s.ankiPermitted) out.add {
            SettingRow("AnkiDroid") {
                SumiButton(if (s.ankiInstalled) "Allow" else "Install") {
                    if (!s.ankiInstalled) {
                        try { startActivity(app.exporter.installIntent()) } catch (e: Exception) {
                            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://f-droid.org/packages/com.ichi2.anki/")))
                        }
                    } else permissions.launch(app.exporter.requestPermissionIntent())
                }
            }
        }
        if (out.isEmpty()) out.add {
            SettingRow("Permissions") { Text("All granted", style = SumiC.style(13.sp, SumiC.secondary)) }
        }
        return out
    }

    /** The main call to action: Start session, Set region, or Stop session with the running dot. */
    @Composable
    private fun SessionButton(s: SetupUi, modifier: Modifier) {
        val needRegion = !s.sessionActive && needsRegionForLive(s.mode, s.regionCount)
        val shape = RoundedCornerShape(12.dp)
        val focus = androidx.compose.runtime.remember { FocusRequester() }
        Box(
            modifier
                .fillMaxWidth()
                .focusRequester(focus)
                .sumiClickable(
                    shape,
                    fill = if (s.sessionActive) SumiC.row else SumiC.accent,
                    stroke = if (s.sessionActive) SumiC.outline else androidx.compose.ui.graphics.Color.Transparent,
                ) {
                    when {
                        s.sessionActive -> {
                            CaptureService.stop(this)
                            window.decorView.postDelayed({ refresh() }, 300)
                        }
                        needRegion -> openRegions() // closes itself when there is no frame yet
                        else -> requestConsent()
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                if (s.sessionActive) {
                    Box(Modifier.size(10.dp).background(SumiC.positive, CircleShape))
                    Spacer(Modifier.width(10.dp))
                }
                Text(
                    if (s.sessionActive) "Stop session" else if (needRegion) "Set region" else "Start session",
                    style = SumiC.style(17.sp, if (s.sessionActive) SumiC.text else SumiC.onAccent, FontWeight.SemiBold),
                )
                if (s.sessionActive) Spacer(Modifier.width(20.dp)) // balances the dot, keeping the label centred
            }
        }
        // Gamepad users land on the main action first.
        androidx.compose.runtime.LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    }

    private fun offlineModelsUi(target: String, states: Map<String, OfflineModels.State>): OfflineModelsUi {
        val models = app.offlineModels
        val needed = models.directionsFor(target)
        return OfflineModelsUi(
            needed = needed,
            otherInstalled = states.filter { (d, st) -> d !in needed && d != HyMt2Engine.KEY && d != GemmaE2BEngine.KEY && st != OfflineModels.State.NotInstalled }.keys.sorted(),
            states = states,
            sizes = states.keys.associateWith { models.size(it) },
            supported = models.supported,
            llmState = states[HyMt2Engine.KEY] ?: OfflineModels.State.NotInstalled,
            llmSize = models.size(HyMt2Engine.KEY),
            llmSupported = models.llmSupported,
            totalRam = models.totalRam,
            gemmaState = states[GemmaE2BEngine.KEY] ?: OfflineModels.State.NotInstalled,
            gemmaSize = models.size(GemmaE2BEngine.KEY),
            gemmaSupported = models.gemmaSupported,
        )
    }

    companion object {
        const val EXTRA_REQUEST_CONSENT = "request_consent"
        const val PREF_MODE = "main.mode"
    }
}

/** Live reads only inside regions, so it cannot start without one. */
internal fun needsRegionForLive(mode: OcrMode, regionCount: Int): Boolean = mode == OcrMode.LIVE && regionCount == 0

/**
 * The Translate lines row's summary. [onPhone] is whether the offline models for the target are downloaded; the
 * server only shows when it is what will be used.
 */
internal fun translationSummary(t: TranslationSettings, onPhone: Boolean): String {
    val into = languageName(t.targetLanguage)
    return when {
        !onPhone && !t.serverConfigured -> "Off · no model downloaded yet"
        !t.showInPopup -> "Off"
        onPhone -> "On this phone → $into"
        else -> "${t.serverModel} → $into"
    }
}

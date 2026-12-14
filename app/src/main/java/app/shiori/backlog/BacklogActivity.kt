package app.shiori.backlog

import android.content.Context
import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import app.shiori.anki.AnkiAddFlow
import app.shiori.audio.MediaClipPlayer
import app.shiori.backlog.ui.BacklogHost
import app.shiori.backlog.ui.BacklogScreen
import app.shiori.MainActivity
import app.shiori.container
import app.shiori.settings.SettingsPage
import app.shiori.prefs.AppPrefs
import app.shiori.ui.SumiTheme
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The lines the game showed during a session, to read and mine for Anki cards afterwards. */
class BacklogActivity : ComponentActivity() {
    private val player = MediaClipPlayer()
    private val recordsAudio = MutableStateFlow(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val container = application.container
        val backlog = container.backlog
        val anki = AnkiAddFlow(container.exporter)
        val cards = BacklogCards(
            anki,
            screenshot = { backlog.screenshot(it, Int.MAX_VALUE) },
            voiceCopy = { backlog.audioCopy(it, File(cacheDir, "share")) },
        )
        val host = BacklogHost(
            entries = backlog.entries,
            clear = backlog::clear,
            screenshot = backlog::screenshot,
            audioBytes = backlog::audioBytes,
            loadClip = backlog::loadClip,
            loadSpan = backlog::loadSpan,
            saveClip = backlog::saveClip,
            lookup = { text, index -> container.lookup.at(text, index) },
            hasDictionary = { container.dictionaryDb.enabledDictionaries().isNotEmpty() },
            recordsAudio = recordsAudio.asStateFlow(),
            ankiState = anki::state,
            ankiAdd = cards::add,
            audio = container.wordAudio,
            known = container.knownWords,
            player = player,
            explainGrammar = container.grammar::explain,
            openTranslationSettings = {
                startActivity(
                    Intent(this, MainActivity::class.java)
                        .putExtra(MainActivity.EXTRA_SETTINGS_PAGE, SettingsPage.Translation.name)
                        .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                )
            },
        )
        setContent { SumiTheme { BacklogScreen(host, onBack = ::finish) } }
    }

    override fun onResume() {
        super.onResume()
        recordsAudio.value = application.container.prefs.getBoolean(AppPrefs.GAME_AUDIO, false) &&
            checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
    }

    override fun onStop() {
        player.stop()
        super.onStop()
    }

    override fun onDestroy() {
        player.stop()
        super.onDestroy()
    }

    companion object {
        fun open(context: Context) = context.startActivity(Intent(context, BacklogActivity::class.java))
    }
}

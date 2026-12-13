package app.shiori.settings

import app.shiori.translate.ui.TranslationPage
import app.shiori.dict.ui.DictionaryPage
import app.shiori.translationSummary
import app.shiori.SetupUi
import app.shiori.R
import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.shiori.anki.KnownWords
import app.shiori.audio.WordAudio
import app.shiori.dict.DictionaryDownloads
import app.shiori.anki.DECK_NAME
import app.shiori.anki.MODEL_NAME
import app.shiori.dict.DictionaryRepository
import app.shiori.translate.TranslationSettings
import app.shiori.ui.LocalContentInsets
import app.shiori.ui.ScreenTopBar
import app.shiori.ui.SwitchListItem
import app.shiori.ui.focusRing
import app.shiori.ui.screenMargin
import app.shiori.ui.WindowBreakpoints
import app.shiori.ui.windowWidthDp

/** The Settings categories, in list order. */
enum class SettingsPage(val title: String, @DrawableRes val icon: Int) {
    Dictionaries("Dictionaries", R.drawable.ic_menu_book),
    Anki("Anki", R.drawable.ic_school),
    Translation("Translation", R.drawable.ic_translate),
    GameCapture("Game capture", R.drawable.ic_photo_camera),
    About("About", R.drawable.ic_info),
}

/** What the Settings pages need from the activity. */
class SettingsHost(
    val dictionaries: DictionaryRepository,
    val downloads: DictionaryDownloads,
    val audio: WordAudio,
    val known: KnownWords,
    val dictReload: Int,
    val onDictChanged: () -> Unit,
    val onAnki: () -> Unit,
    val translate: suspend (String) -> String,
    val saveTranslation: (TranslationSettings) -> Unit,
    val setSaveFrames: (Boolean) -> Unit,
    val versionName: String,
)

/**
 * The Settings destination. [page] is the open category (null shows the list on narrow windows; wide windows show the
 * list and the page together and fall back to the first category).
 */
@Composable
fun SettingsScreen(s: SetupUi, dictCount: Int, host: SettingsHost, page: SettingsPage?, onPage: (SettingsPage?) -> Unit) {
    if (windowWidthDp() >= WindowBreakpoints.TWO_PANE) {
        val open = page ?: SettingsPage.entries.first()
        Scaffold(topBar = { ScreenTopBar("Settings") }, contentWindowInsets = LocalContentInsets.current) { inner ->
            Row(Modifier.fillMaxSize().padding(inner)) {
                CategoryList(s, dictCount, host.versionName, open, Modifier.width(360.dp).fillMaxHeight(), onPage)
                VerticalDivider(Modifier.fillMaxHeight())
                Column(Modifier.weight(1f).fillMaxHeight()) {
                    Text(
                        open.title, style = MaterialTheme.typography.titleLarge,
                        modifier = Modifier.padding(horizontal = screenMargin(), vertical = 16.dp),
                    )
                    PageContent(open, s, host, Modifier.weight(1f).fillMaxWidth())
                }
            }
        }
    } else if (page == null) {
        Scaffold(topBar = { ScreenTopBar("Settings") }, contentWindowInsets = LocalContentInsets.current) { inner ->
            CategoryList(s, dictCount, host.versionName, null, Modifier.fillMaxSize().padding(inner), onPage)
        }
    } else {
        BackHandler { onPage(null) }
        Scaffold(topBar = { ScreenTopBar(page.title, onBack = { onPage(null) }) }, contentWindowInsets = LocalContentInsets.current) { inner ->
            PageContent(page, s, host, Modifier.fillMaxSize().padding(inner))
        }
    }
}

@Composable
private fun CategoryList(s: SetupUi, dictCount: Int, version: String, selected: SettingsPage?, modifier: Modifier, onPage: (SettingsPage) -> Unit) {
    val wide = windowWidthDp() >= WindowBreakpoints.TWO_PANE
    val margin = screenMargin()
    Box(modifier.verticalScroll(rememberScrollState()), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier.widthIn(max = 640.dp + margin * 2).fillMaxWidth().padding(horizontal = if (wide) 12.dp else 0.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            SettingsPage.entries.forEach { p ->
                val on = p == selected
                val shape = if (wide) MaterialTheme.shapes.large else RectangleShape
                ListItem(
                    leadingContent = { Icon(painterResource(p.icon), contentDescription = null) },
                    headlineContent = { Text(p.title) },
                    supportingContent = { Text(summary(p, s, dictCount, version), maxLines = 2) },
                    trailingContent = if (wide) null else ({ Icon(painterResource(R.drawable.ic_chevron_right), contentDescription = null) }),
                    colors = ListItemDefaults.colors(
                        containerColor = if (on) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
                        headlineColor = if (on) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurface,
                    ),
                    modifier = Modifier
                        .clip(shape)
                        .focusRing(shape)
                        .clickable(role = Role.Button) { onPage(p) },
                )
            }
        }
    }
}

private fun summary(p: SettingsPage, s: SetupUi, dictCount: Int, version: String): String = when (p) {
    SettingsPage.Dictionaries ->
        if (dictCount == 0) "None yet — add one to look up words" else if (dictCount == 1) "1 dictionary" else "$dictCount dictionaries"
    SettingsPage.Anki -> when {
        !s.ankiInstalled -> "AnkiDroid not installed"
        !s.ankiPermitted -> "Needs permission"
        else -> "Deck “$DECK_NAME” · $MODEL_NAME"
    }
    SettingsPage.Translation -> translationSummary(s.translation)
    SettingsPage.GameCapture -> if (s.saveFrames) "Save frames on" else "Save frames off"
    SettingsPage.About -> "Version $version"
}

@Composable
private fun PageContent(page: SettingsPage, s: SetupUi, host: SettingsHost, modifier: Modifier) {
    when (page) {
        SettingsPage.Dictionaries -> DictionaryPage(host.dictionaries, host.downloads, host.audio, modifier, host.dictReload, host.onDictChanged)
        SettingsPage.Anki -> AnkiPage(s, host.known, host.onAnki, modifier)
        SettingsPage.Translation -> TranslationPage(s.translation, host.translate, host.saveTranslation, modifier)
        SettingsPage.GameCapture -> TextPage(modifier) {
            SwitchListItem(
                "Save frames", s.saveFrames, host.setSaveFrames, Modifier.fillMaxWidth(),
                supporting = "Keep recent game frames so you can edit OCR regions later",
            )
        }
        SettingsPage.About -> TextPage(modifier) {
            Text("Shiori", style = MaterialTheme.typography.titleLarge)
            Text("Version ${host.versionName}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(
                "Book typography from ッツ Ebook Reader (BSD-3-Clause).",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(top = 16.dp),
            )
            Text(
                "Voice detection with Silero VAD (MIT licence).",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
    }
}

/** A scrolling page body capped at a readable width. */
@Composable
private fun TextPage(modifier: Modifier, content: @Composable () -> Unit) {
    val margin = screenMargin()
    Box(modifier.verticalScroll(rememberScrollState()), contentAlignment = Alignment.TopStart) {
        Column(Modifier.widthIn(max = 560.dp + margin * 2).fillMaxWidth().padding(horizontal = margin, vertical = 8.dp)) { content() }
    }
}

@Composable
private fun AnkiPage(s: SetupUi, known: KnownWords, onAction: () -> Unit, modifier: Modifier) {
    TextPage(modifier) {
        Text(
            when {
                !s.ankiInstalled -> "AnkiDroid is not installed."
                !s.ankiPermitted -> "AnkiDroid is installed. Shiori needs permission to add cards."
                else -> "AnkiDroid is installed and Shiori can add cards."
            },
            style = MaterialTheme.typography.bodyLarge,
        )
        if (!s.ankiInstalled || !s.ankiPermitted) {
            Button(onClick = onAction, modifier = Modifier.padding(top = 16.dp).focusRing(CircleShape)) {
                Text(if (s.ankiInstalled) "Allow access" else "Install AnkiDroid")
            }
        }
        Text(
            "Cards are added to the deck “$DECK_NAME” with the note type “$MODEL_NAME”.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 16.dp),
        )
        KnownWordsRow(known, s.ankiInstalled, s.ankiPermitted, Modifier.padding(top = 16.dp))
    }
}

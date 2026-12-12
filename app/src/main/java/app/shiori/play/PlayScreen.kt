package app.shiori.play

import app.shiori.SetupUi
import app.shiori.R
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import app.shiori.hotkey.keysLabel
import app.shiori.overlay.regionLabel
import app.shiori.session.LiveInterval
import app.shiori.session.OcrMode
import app.shiori.ui.LocalContentInsets
import app.shiori.ui.ScreenTopBar
import app.shiori.ui.SwitchListItem
import app.shiori.ui.focusRing
import app.shiori.ui.screenMargin

/** What the Play screen can ask the activity to do. */
class PlayActions(
    val onStart: () -> Unit,
    val onStop: () -> Unit,
    val onSetRegion: () -> Unit,
    val onMode: (OcrMode) -> Unit,
    val onInterval: (Int) -> Unit,
    val onFurigana: (Boolean) -> Unit,
    val onGameAudio: (Boolean) -> Unit,
    val onHotkey: () -> Unit,
    val onAllowAccessibility: () -> Unit,
    val onAddDictionary: () -> Unit,
    val onBacklog: () -> Unit,
)

/** The Play destination: session card, how OCR is triggered, hotkey and region, and what is still missing. */
@Composable
fun PlayScreen(s: SetupUi, actions: PlayActions, backlogCount: Int) {
    val margin = screenMargin()
    Scaffold(topBar = { ScreenTopBar("Play") }, contentWindowInsets = LocalContentInsets.current) { inner ->
        Box(Modifier.fillMaxSize().padding(inner), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier
                    .widthIn(max = 640.dp + margin * 2)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = margin, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                SessionCard(s, actions)
                BacklogRow(backlogCount, actions.onBacklog)
                val missing = s.status.missing()
                if (missing.isNotEmpty()) SetupChecklist(missing, actions)
                PlaySettings(s, actions)
            }
        }
    }
}

@Composable
private fun SessionCard(s: SetupUi, actions: PlayActions) {
    val focus = remember { FocusRequester() }
    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
    ) {
        Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
            if (s.sessionActive) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(12.dp).background(MaterialTheme.colorScheme.tertiary, CircleShape))
                    Text(
                        "Session running", style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.weight(1f).padding(start = 12.dp),
                    )
                    FilledTonalButton(
                        onClick = actions.onStop,
                        modifier = Modifier.focusRequester(focus).focusRing(CircleShape),
                    ) { Text("Stop") }
                }
            } else {
                Button(
                    onClick = actions.onStart,
                    modifier = Modifier.widthIn(max = 400.dp).fillMaxWidth().focusRequester(focus).focusRing(CircleShape),
                ) { Text("Start session") }
            }
        }
    }
    // Gamepad users land on the main action first.
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
}

@Composable
private fun BacklogRow(count: Int, onClick: () -> Unit) {
    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
    ) {
        ListItem(
            headlineContent = { Text("Backlog") },
            supportingContent = {
                Text(
                    when (count) {
                        0 -> "Lines from the game appear here"
                        1 -> "1 line"
                        else -> "$count lines"
                    },
                )
            },
            trailingContent = {
                Icon(painterResource(R.drawable.ic_chevron_right), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            modifier = Modifier.focusRing(MaterialTheme.shapes.medium).clickable(onClick = onClick),
        )
    }
}

@Composable
private fun SetupChecklist(missing: List<String>, actions: PlayActions) {
    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
    ) {
        Text(
            "Finish setting up", style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp),
        )
        missing.forEach { item ->
            val (why, action, onClick) = when (item) {
                "Accessibility" -> Triple("Lets the hotkey work over games", "Allow", actions.onAllowAccessibility)
                "Hotkey" -> Triple("Pick the button that reads the screen", "Set", actions.onHotkey)
                else -> Triple("Needed to look up words", "Add", actions.onAddDictionary)
            }
            ListItem(
                headlineContent = { Text(item) },
                supportingContent = { Text(why) },
                leadingContent = {
                    Icon(painterResource(R.drawable.ic_error_outline), contentDescription = "Missing", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                },
                trailingContent = {
                    OutlinedButton(onClick = onClick, modifier = Modifier.focusRing(CircleShape)) { Text(action) }
                },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            )
        }
    }
}

@Composable
private fun PlaySettings(s: SetupUi, actions: PlayActions) {
    val transparent = ListItemDefaults.colors(containerColor = Color.Transparent)
    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
    ) {
        ListItem(
            headlineContent = { Text("Mode") },
            trailingContent = {
                Segmented(OcrMode.entries.map { it.label }, OcrMode.entries.indexOf(s.mode)) { actions.onMode(OcrMode.entries[it]) }
            },
            colors = transparent,
        )
        if (s.mode == OcrMode.LIVE) {
            ListItem(
                headlineContent = { Text("Interval") },
                supportingContent = {
                    Box(Modifier.padding(top = 8.dp)) {
                        val choices = LiveInterval.choices
                        Segmented(choices.map { "$it s" }, choices.indexOf(s.intervalSeconds)) { actions.onInterval(choices[it]) }
                    }
                },
                colors = transparent,
            )
        }
        SwitchListItem(
            "Furigana over game text", s.furigana, actions.onFurigana, Modifier.fillMaxWidth(),
            supporting = "Show readings above kanji in the game's text.",
        )
        SwitchListItem(
            "Record game audio", s.gameAudio, actions.onGameAudio, Modifier.fillMaxWidth(),
            supporting = "Keeps the last 30 seconds of game sound to add the voice line to cards",
        )
        ListItem(
            headlineContent = { Text("Hotkey") },
            trailingContent = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (s.status.hotkeyKeys.isNotEmpty()) {
                        Text(
                            keysLabel(s.status.hotkeyKeys),
                            style = MaterialTheme.typography.labelLarge,
                            modifier = Modifier
                                .background(MaterialTheme.colorScheme.surfaceContainerHighest, MaterialTheme.shapes.small)
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                        )
                        Spacer(Modifier.width(12.dp))
                    }
                    OutlinedButton(onClick = actions.onHotkey, modifier = Modifier.focusRing(CircleShape)) {
                        Text(if (s.recording) "Recording…" else "Set")
                    }
                }
            },
            colors = transparent,
        )
        ListItem(
            headlineContent = { Text("OCR region") },
            supportingContent = { Text(regionLabel(s.regionCount)) },
            trailingContent = {
                // Regions are drawn on a captured frame, so Edit waits for the first hotkey read.
                OutlinedButton(onClick = actions.onSetRegion, enabled = s.hasFrame, modifier = Modifier.focusRing(CircleShape)) { Text("Edit") }
            },
            colors = transparent,
        )
    }
}

/** Single-choice segmented buttons; a selected segment shows M3's check mark so it is not colour alone. */
@Composable
private fun Segmented(labels: List<String>, selected: Int, onPick: (Int) -> Unit) {
    SingleChoiceSegmentedButtonRow {
        labels.forEachIndexed { i, label ->
            SegmentedButton(
                selected = i == selected,
                onClick = { if (i != selected) onPick(i) },
                shape = SegmentedButtonDefaults.itemShape(i, labels.size),
                modifier = Modifier.focusRing(SegmentedButtonDefaults.itemShape(i, labels.size)),
                label = { Text(label) },
            )
        }
    }
}

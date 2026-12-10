package app.shiori.settings

import android.text.format.DateUtils
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.shiori.anki.KnownWords
import app.shiori.anki.KnownWordsStatus
import app.shiori.anki.ankiAccessProblem
import app.shiori.ui.focusRing
import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope

private const val DEFAULT_FIELD_RULE = "the first field named Word, Expression, Key, Vocab or Front, else the first field"

/** The "Known words" row of the Anki page; opens the picker for decks and word field. */
@Composable
fun KnownWordsRow(known: KnownWords, ankiInstalled: Boolean, ankiPermitted: Boolean, modifier: Modifier = Modifier) {
    var open by rememberSaveable { mutableStateOf(false) }
    val status by known.status.collectAsState()
    val access = ankiAccessProblem(ankiInstalled, ankiPermitted)
    val problem = status.problem ?: access
    ListItem(
        headlineContent = { Text("Known words") },
        supportingContent = {
            Column {
                Text("Words in these Anki decks count as known")
                if (problem != null) Text(problem, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
        },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = modifier.clickable(role = Role.Button) { open = true },
    )
    if (open) KnownWordsDialog(known, ankiInstalled && ankiPermitted, problem) { open = false }
}

@Composable
private fun KnownWordsDialog(known: KnownWords, canRead: Boolean, problem: String?, onDismiss: () -> Unit) {
    val settings by known.settings.collectAsState()
    val status by known.status.collectAsState()
    val scope = rememberCoroutineScope()
    val decks by produceState(emptyList<String>(), canRead) { value = if (canRead) known.availableDecks() else emptyList() }
    val fields by produceState(emptyList<String>(), canRead) { value = if (canRead) known.availableFields() else emptyList() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Known words") },
        text = {
            Column(Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState())) {
                Text(summary(status), style = MaterialTheme.typography.bodyMedium)
                if (problem != null) {
                    Text(problem, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                }
                Button(
                    onClick = { scope.launch { known.refresh() } },
                    enabled = canRead && settings.decks.isNotEmpty() && !status.refreshing,
                    modifier = Modifier.padding(top = 8.dp),
                ) { Text(if (status.refreshing) "Reading…" else "Refresh") }

                Text("Decks", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 16.dp))
                if (decks.isEmpty()) {
                    Text(
                        if (canRead) "No decks found" else "Allow AnkiDroid access to see your decks",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                decks.forEach { deck ->
                    val on = deck in settings.decks
                    ListItem(
                        headlineContent = { Text(deck) },
                        leadingContent = { Checkbox(checked = on, onCheckedChange = null) },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        modifier = Modifier.toggleable(on, role = Role.Checkbox) { known.setDecks(if (it) settings.decks + deck else settings.decks - deck) },
                    )
                }

                Text("Word field", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 16.dp))
                FieldOption("Default", DEFAULT_FIELD_RULE, settings.field.isBlank()) { known.setField("") }
                (fields + settings.field).filter { it.isNotBlank() }.distinct().forEach { field ->
                    FieldOption(field, null, settings.field == field) { known.setField(field) }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss, modifier = Modifier.focusRing(MaterialTheme.shapes.large)) { Text("Done") } },
    )
}

@Composable
private fun FieldOption(label: String, supporting: String?, selected: Boolean, onSelect: () -> Unit) {
    ListItem(
        headlineContent = { Text(label) },
        supportingContent = supporting?.let { { Text(it) } },
        leadingContent = { RadioButton(selected = selected, onClick = null) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier.fillMaxWidth().selectable(selected, role = Role.RadioButton, onClick = onSelect),
    )
}

private fun summary(status: KnownWordsStatus): String {
    val readAt = status.readAtMillis ?: return "No words read yet"
    val words = if (status.count == 1) "1 known word" else "${status.count} known words"
    val ago = DateUtils.getRelativeTimeSpanString(readAt, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS)
    return "$words, read $ago"
}

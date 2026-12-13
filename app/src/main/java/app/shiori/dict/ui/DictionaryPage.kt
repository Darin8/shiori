package app.shiori.dict.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.shiori.R
import app.shiori.audio.PackState
import app.shiori.audio.WordAudio
import app.shiori.dict.DictionaryDownloads
import app.shiori.dict.DownloadState
import app.shiori.dict.addAllCandidates
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.shiori.dict.RecommendedDictionary
import app.shiori.dict.formatProgress
import app.shiori.dict.notInstalled
import app.shiori.dict.DictInfo
import app.shiori.dict.DictionaryChange
import app.shiori.dict.DictionaryRepository
import app.shiori.ui.focusRing
import app.shiori.ui.screenMargin
import kotlinx.coroutines.launch

/**
 * Settings > Dictionaries: enable, order, delete and add. The [dictionaries] repository works off the main thread and
 * returns the new list (with a message when it failed, shown as a snackbar), then [onChanged] fires.
 */
@Composable
fun DictionaryPage(
    dictionaries: DictionaryRepository,
    downloads: DictionaryDownloads,
    audio: WordAudio,
    modifier: Modifier = Modifier,
    reloadKey: Any? = null,
    onChanged: () -> Unit = {},
    initial: List<DictInfo>? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var infos by remember { mutableStateOf(initial ?: emptyList()) }
    var busy by remember { mutableStateOf(false) }
    var loaded by remember { mutableStateOf(initial != null) }
    var deleting by remember { mutableStateOf<DictInfo?>(null) }
    val snackbar = remember { SnackbarHostState() }
    val margin = screenMargin()
    // Downloads run in the app-level holder, so they survive leaving this page; the page starts, cancels and observes.
    val downloadStates by downloads.states.collectAsStateWithLifecycle()
    val imports by downloads.imports.collectAsState()

    fun run(work: suspend () -> DictionaryChange) {
        scope.launch {
            busy = true
            val change = work()
            infos = change.infos
            busy = false
            onChanged()
            change.error?.let { snackbar.currentSnackbarData?.dismiss(); snackbar.showSnackbar(it) }
        }
    }

    // A finished import (also one that finished while this page was away) changes the list.
    LaunchedEffect(reloadKey, imports) {
        if (initial == null) infos = dictionaries.list()
        loaded = true
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) run { dictionaries.import { context.contentResolver.openInputStream(uri) } }
    }

    val audioPicker = rememberLauncherForActivityResult(OpenPersistableDocument()) { uri: Uri? ->
        if (uri != null) scope.launch {
            audio.choose(uri)?.let { snackbar.currentSnackbarData?.dismiss(); snackbar.showSnackbar(it) }
        }
    }
    val audioState by audio.state.collectAsState()

    Box(modifier.fillMaxSize()) {
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = margin, end = margin, top = 8.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item(key = "word-audio") {
                WordAudioRow(audioState, onChoose = { audioPicker.launch(arrayOf("*/*")) }, onRemove = { scope.launch { audio.clear() } })
            }
            if (loaded && infos.isEmpty() && !busy) {
                item {
                    Text(
                        "Add Yomitan dictionaries: a term dictionary such as Jitendex or JMdict, and optionally a frequency list such as JPDB.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 8.dp),
                    )
                }
            }
            itemsIndexed(infos, key = { _, d -> d.title }) { i, d ->
                DictionaryRow(
                    d, i, infos.size, busy,
                    onToggle = { on -> run { dictionaries.setEnabled(d.title, on) } },
                    onMove = { delta -> run { dictionaries.move(d.title, delta) } },
                    onDelete = { deleting = d },
                )
            }
            val recommended = if (loaded) notInstalled(infos.map { it.title }) else emptyList()
            if (recommended.isNotEmpty()) {
                item(key = "recommended-header") {
                    val addable = addAllCandidates(recommended, downloadStates)
                    Row(
                        Modifier.fillMaxWidth().padding(start = 16.dp, top = 16.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "Recommended",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.weight(1f),
                        )
                        if (addable.isNotEmpty()) {
                            TextButton(onClick = { downloads.startAll(addable) }, enabled = !busy, modifier = Modifier.focusRing(CircleShape)) {
                                Text("Add all")
                            }
                        }
                    }
                }
                items(recommended, key = { "rec-" + it.identity }) { r ->
                    RecommendedRow(
                        r,
                        state = downloadStates[r.identity],
                        canStart = !busy,
                        onDownload = { downloads.start(r) },
                        onCancel = { downloads.cancel(r) },
                    )
                }
            }
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(start = margin, end = margin, bottom = margin + 72.dp))
        ExtendedFloatingActionButton(
            onClick = { if (!busy) picker.launch(arrayOf("application/zip")) },
            icon = { Icon(painterResource(R.drawable.ic_add), contentDescription = null) },
            text = { Text("Add dictionary") },
            modifier = Modifier.align(Alignment.BottomEnd).padding(margin).focusRing(MaterialTheme.shapes.large),
        )
    }

    deleting?.let { d ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Delete “${d.title}”?") },
            text = { Text("You'll need the file to add it again.") },
            confirmButton = {
                TextButton(onClick = { deleting = null; run { dictionaries.delete(d.title) } }, modifier = Modifier.focusRing(CircleShape)) { Text("Delete") }
            },
            dismissButton = {
                TextButton(onClick = { deleting = null }, modifier = Modifier.focusRing(CircleShape)) { Text("Cancel") }
            },
        )
    }
}

/** Same picker as a dictionary file, but the grant has to outlive the session: the pack is opened in place from now on. */
private class OpenPersistableDocument : ActivityResultContracts.OpenDocument() {
    override fun createIntent(context: Context, input: Array<String>): Intent =
        super.createIntent(context, input).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
}

@Composable
private fun WordAudioRow(state: PackState, onChoose: () -> Unit, onRemove: () -> Unit) {
    ListItem(
        headlineContent = { Text("Word audio") },
        supportingContent = {
            when (state) {
                PackState.Unset -> Text("Local audio pack (android.db) for pronunciations")
                is PackState.Ready -> Text(state.name, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                is PackState.Unreadable -> Text(
                    "${state.name}: ${state.message}", color = MaterialTheme.colorScheme.error, maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
            }
        },
        trailingContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (state != PackState.Unset) TextButton(onClick = onRemove, modifier = Modifier.focusRing(CircleShape)) { Text("Remove") }
                FilledTonalButton(onClick = onChoose, modifier = Modifier.focusRing(CircleShape)) {
                    Text(if (state == PackState.Unset) "Choose file" else "Change")
                }
            }
        },
        colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        modifier = Modifier.clip(MaterialTheme.shapes.medium),
    )
}

@Composable
private fun DictionaryRow(
    d: DictInfo,
    index: Int,
    count: Int,
    busy: Boolean,
    onToggle: (Boolean) -> Unit,
    onMove: (Int) -> Unit,
    onDelete: () -> Unit,
) {
    val meta = dictMeta(d.revision)
    ListItem(
        leadingContent = {
            Switch(
                checked = d.enabled, onCheckedChange = onToggle,
                modifier = Modifier.focusRing(CircleShape).semantics { contentDescription = "Use ${d.title}" },
            )
        },
        headlineContent = { Text(d.title, maxLines = 1, overflow = TextOverflow.MiddleEllipsis) },
        supportingContent = if (meta.isEmpty()) null else ({ Text(meta, maxLines = 1) }),
        trailingContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                RowIcon(R.drawable.ic_arrow_upward, "Move up", index > 0 && !busy) { onMove(-1) }
                RowIcon(R.drawable.ic_arrow_downward, "Move down", index < count - 1 && !busy) { onMove(1) }
                RowIcon(R.drawable.ic_delete, "Delete", !busy, onClick = onDelete)
            }
        },
        colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        modifier = Modifier.clip(MaterialTheme.shapes.medium),
    )
}

@Composable
private fun RecommendedRow(
    r: RecommendedDictionary,
    state: DownloadState?,
    canStart: Boolean,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
) {
    val error = (state as? DownloadState.Failed)?.message
    ListItem(
        headlineContent = { Text(r.title) },
        supportingContent = {
            Column {
                when (state) {
                    is DownloadState.Queued -> Text("Queued")
                    is DownloadState.Importing -> {
                        Text("Importing…")
                        LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp))
                    }
                    is DownloadState.Downloading -> {
                        Text(if (state.done == 0L) "Connecting…" else formatProgress(state.done, state.total))
                        if (state.total > 0) {
                            LinearProgressIndicator(
                                progress = { (state.done.toFloat() / state.total).coerceIn(0f, 1f) },
                                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                            )
                        } else {
                            LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp))
                        }
                    }
                    else -> {
                        Text(r.description + " · ${r.sizeMb} MB")
                        if (error != null) Text(error, color = MaterialTheme.colorScheme.error)
                    }
                }
                Text(
                    r.licence,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        },
        trailingContent = {
            when (state) {
                is DownloadState.Importing -> Unit
                is DownloadState.Queued, is DownloadState.Downloading -> TextButton(onClick = onCancel, modifier = Modifier.focusRing(CircleShape)) { Text("Cancel") }
                else -> FilledTonalButton(onClick = onDownload, enabled = canStart, modifier = Modifier.focusRing(CircleShape)) {
                    if (error == null) {
                        Icon(painterResource(R.drawable.ic_file_download), contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                    }
                    Text(if (error == null) "Download" else "Try again")
                }
            }
        },
        colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        modifier = Modifier.clip(MaterialTheme.shapes.medium),
    )
}

@Composable
private fun RowIcon(id: Int, description: String, enabled: Boolean, onClick: () -> Unit) {
    IconButton(onClick = onClick, enabled = enabled, modifier = Modifier.focusRing(CircleShape)) {
        Icon(painterResource(id), contentDescription = description)
    }
}

/** Short second line for a dictionary row: "Terms, 2025.02.11.0" becomes "Terms 2025-02-11"; never cut mid-word. */
internal fun dictMeta(revision: String?): String {
    if (revision.isNullOrBlank()) return ""
    var s = revision.trim().replace(",", "")
    s = Regex("""(\d{4})[.-](\d{2})[.-](\d{2})(?:\.\d+)*""").replace(s) { "${it.groupValues[1]}-${it.groupValues[2]}-${it.groupValues[3]}" }
    while (s.length > 24 && s.contains(' ')) s = s.substringBeforeLast(' ')
    return s
}

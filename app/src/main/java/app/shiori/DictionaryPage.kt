package app.shiori

import android.net.Uri
import android.util.Log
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
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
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
import app.shiori.dict.DictionaryDownloadException
import app.shiori.dict.RecommendedDictionary
import app.shiori.dict.downloadAndImport
import app.shiori.dict.formatProgress
import app.shiori.dict.notInstalled
import app.shiori.dict.DictInfo
import app.shiori.dict.DictionaryDb
import app.shiori.dict.importYomitanZip
import app.shiori.ui.focusRing
import app.shiori.ui.screenMargin
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Settings > Dictionaries: enable, order, delete and add. Database work runs on IO, then the list is reloaded and
 * [onChanged] fires. Deleting asks first, since the file is needed to add the dictionary again.
 */
@Composable
fun DictionaryPage(
    db: () -> DictionaryDb,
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
    val margin = screenMargin()
    // One recommended download at a time. Leaving the page cancels the download (no background service); an import
    // that has already started still finishes, and the list is reloaded the next time the page opens.
    var downloading by remember { mutableStateOf<RecommendedDictionary?>(null) }
    var progress by remember { mutableStateOf<Pair<Long, Long>?>(null) }
    var importing by remember { mutableStateOf(false) }
    var downloadJob by remember { mutableStateOf<Job?>(null) }
    val errors = remember { mutableStateMapOf<String, String>() }

    fun download(r: RecommendedDictionary) {
        errors.remove(r.identity)
        downloading = r
        progress = null
        importing = false
        downloadJob = scope.launch {
            try {
                downloadAndImport(r, context.cacheDir, db, { done, total -> progress = done to total }, { importing = true })
                infos = withContext(Dispatchers.IO) { db().dictionaryInfos() }
                onChanged()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("Shiori", "recommended dictionary failed", e)
                errors[r.identity] = (e as? DictionaryDownloadException)?.message ?: "Couldn't add ${r.title}: ${e.message ?: e.javaClass.simpleName}."
            } finally {
                downloading = null
                importing = false
                downloadJob = null
            }
        }
    }

    fun run(work: () -> Unit) {
        scope.launch {
            busy = true
            infos = withContext(Dispatchers.IO) {
                try { work() } catch (e: Exception) { Log.e("Shiori", "dictionary action failed", e) }
                db().dictionaryInfos()
            }
            busy = false
            onChanged()
        }
    }

    LaunchedEffect(reloadKey) {
        if (initial == null) infos = withContext(Dispatchers.IO) { db().dictionaryInfos() }
        loaded = true
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) run { context.contentResolver.openInputStream(uri)?.use { importYomitanZip(it, db()) } }
    }

    Box(modifier.fillMaxSize()) {
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = margin, end = margin, top = 8.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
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
                    onToggle = { on -> run { db().setEnabled(d.title, on) } },
                    onMove = { delta -> run { db().move(d.title, delta) } },
                    onDelete = { deleting = d },
                )
            }
            val recommended = if (loaded) notInstalled(infos.map { it.title }) else emptyList()
            if (recommended.isNotEmpty()) {
                item(key = "recommended-header") {
                    Text(
                        "Recommended",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp),
                    )
                }
                items(recommended, key = { "rec-" + it.identity }) { r ->
                    RecommendedRow(
                        r,
                        active = downloading == r,
                        progress = progress,
                        importing = importing,
                        error = errors[r.identity],
                        canStart = downloading == null && !busy,
                        onDownload = { download(r) },
                        onCancel = { downloadJob?.cancel() },
                    )
                }
            }
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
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
                TextButton(onClick = { deleting = null; run { db().delete(d.title) } }, modifier = Modifier.focusRing(CircleShape)) { Text("Delete") }
            },
            dismissButton = {
                TextButton(onClick = { deleting = null }, modifier = Modifier.focusRing(CircleShape)) { Text("Cancel") }
            },
        )
    }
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
    active: Boolean,
    progress: Pair<Long, Long>?,
    importing: Boolean,
    error: String?,
    canStart: Boolean,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
) {
    ListItem(
        headlineContent = { Text(r.title) },
        supportingContent = {
            Column {
                when {
                    active && importing -> {
                        Text("Importing…")
                        LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp))
                    }
                    active -> {
                        val (done, total) = progress ?: (0L to -1L)
                        Text(if (progress == null) "Connecting…" else formatProgress(done, total))
                        if (total > 0) {
                            LinearProgressIndicator(progress = { (done.toFloat() / total).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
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
            when {
                active && importing -> Unit
                active -> TextButton(onClick = onCancel, modifier = Modifier.focusRing(CircleShape)) { Text("Cancel") }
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

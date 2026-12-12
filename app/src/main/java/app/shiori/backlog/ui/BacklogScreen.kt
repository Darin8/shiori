package app.shiori.backlog.ui

import android.database.sqlite.SQLiteException
import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.shiori.LOG_TAG
import app.shiori.R
import app.shiori.backlog.BacklogEntry
import app.shiori.dict.LookupResult
import app.shiori.overlay.AddState
import app.shiori.overlay.EntryPopup
import app.shiori.ui.focusRing
import app.shiori.ui.screenMargin
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val THUMBNAIL_WIDTH_PX = 320
private const val DETAIL_WIDTH_PX = 1600

/** The Backlog screen: the saved lines newest first, and one line opened with its screenshot, voice and tappable text. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BacklogScreen(host: BacklogHost, onBack: () -> Unit) {
    val entries by host.entries.collectAsStateWithLifecycle()
    var openId by rememberSaveable { mutableStateOf<Long?>(null) }
    var confirmClear by rememberSaveable { mutableStateOf(false) }
    val open = entries.firstOrNull { it.id == openId }
    BackHandler(enabled = open != null) { openId = null }
    DisposableEffect(host) { onDispose { host.player.stop() } }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Backlog", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = { if (open != null) openId = null else onBack() }, modifier = Modifier.focusRing(CircleShape)) {
                        Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = "Back")
                    }
                },
                actions = {
                    if (entries.isNotEmpty()) {
                        TextButton(onClick = { confirmClear = true }, modifier = Modifier.focusRing(CircleShape)) { Text("Clear") }
                    }
                },
            )
        },
    ) { inner ->
        val margin = screenMargin()
        Box(Modifier.fillMaxSize().padding(inner), contentAlignment = Alignment.TopCenter) {
            val content = Modifier.widthIn(max = 640.dp + margin * 2).fillMaxWidth()
            when {
                open != null -> BacklogDetail(host, open, content.padding(horizontal = margin))
                entries.isEmpty() -> Box(content.fillMaxSize().padding(margin), contentAlignment = Alignment.Center) {
                    Text(
                        "Lines from the game appear here while a session runs.",
                        style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                else -> BacklogList(host, entries, content, margin) { openId = it.id }
            }
        }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Clear the backlog?") },
            text = { Text("Deletes all ${entries.size} lines and their screenshots.") },
            confirmButton = {
                TextButton(onClick = { confirmClear = false; host.clear() }, modifier = Modifier.focusRing(CircleShape)) { Text("Clear") }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }, modifier = Modifier.focusRing(CircleShape)) { Text("Cancel") }
            },
        )
    }
}

@Composable
private fun BacklogList(
    host: BacklogHost,
    entries: List<BacklogEntry>,
    modifier: Modifier,
    margin: Dp,
    onOpen: (BacklogEntry) -> Unit,
) {
    LazyColumn(modifier, contentPadding = PaddingValues(horizontal = margin, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items(entries, key = { it.id }) { entry ->
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
                ListItem(
                    headlineContent = { Text(entry.text, maxLines = 3, overflow = TextOverflow.Ellipsis) },
                    supportingContent = if (entry.hasAudio) ({ Text("Voice clip") }) else null,
                    leadingContent = {
                        Screenshot(host, entry, THUMBNAIL_WIDTH_PX, Modifier.size(width = 96.dp, height = 64.dp).clip(MaterialTheme.shapes.small), ContentScale.Crop)
                    },
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    modifier = Modifier.focusRing(MaterialTheme.shapes.medium).clickable { onOpen(entry) },
                )
            }
        }
    }
}

@Composable
private fun Screenshot(host: BacklogHost, entry: BacklogEntry, maxWidth: Int, modifier: Modifier, scale: ContentScale) {
    val image by produceState<ImageBitmap?>(null, entry.id, entry.updatedAt) {
        value = host.screenshot(entry, maxWidth)?.asImageBitmap()
    }
    val shown = image
    if (shown != null) {
        Image(shown, contentDescription = "Screenshot of the game", modifier = modifier, contentScale = scale)
    } else {
        Box(modifier.background(MaterialTheme.colorScheme.surfaceContainerHighest))
    }
}

@Composable
private fun BacklogDetail(host: BacklogHost, entry: BacklogEntry, modifier: Modifier) {
    var index by rememberSaveable(entry.id) { mutableIntStateOf(-1) }
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    val results by produceState<List<LookupResult>>(emptyList(), entry.id, entry.text, index) {
        value = emptyList()
        if (index < 0) return@produceState
        value = try {
            withContext(Dispatchers.IO) { host.lookup(entry.text, index) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: SQLiteException) {
            Log.e(LOG_TAG, "looking up a backlog word failed", e)
            emptyList()
        }
    }
    val scope = rememberCoroutineScope()
    Column(modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Screenshot(host, entry, DETAIL_WIDTH_PX, Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium), ContentScale.FillWidth)
        if (entry.hasAudio) {
            FilledTonalButton(
                onClick = { scope.launch { host.audioBytes(entry)?.let { host.player.play(it) } } },
                modifier = Modifier.focusRing(CircleShape),
            ) { Text("Play voice") }
        }
        val matched = results.firstOrNull()?.matched?.length ?: 0
        val highlight = MaterialTheme.colorScheme.primaryContainer
        val text = remember(entry.text, index, matched, highlight) { highlighted(entry.text, index, matched, highlight) }
        Text(
            text,
            style = MaterialTheme.typography.titleLarge,
            onTextLayout = { layout = it },
            modifier = Modifier.fillMaxWidth().pointerInput(entry.text) {
                detectTapGestures { pos ->
                    val at = layout?.getOffsetForPosition(pos) ?: return@detectTapGestures
                    if (at in entry.text.indices) index = at
                }
            },
        )
        Text(
            "Tap a word to look it up.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = 16.dp),
        )
    }
    if (results.isNotEmpty()) EntrySheet(host, entry, index, results) { index = -1 }
}

private fun highlighted(text: String, start: Int, length: Int, color: Color): AnnotatedString = buildAnnotatedString {
    if (start !in text.indices || length <= 0) {
        append(text)
        return@buildAnnotatedString
    }
    val end = (start + length).coerceAtMost(text.length)
    append(text.substring(0, start))
    withStyle(SpanStyle(background = color)) { append(text.substring(start, end)) }
    append(text.substring(end))
}

/** The app's entry popup in a bottom sheet, with Add to Anki using the entry's sentence, screenshot and voice. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EntrySheet(host: BacklogHost, entry: BacklogEntry, index: Int, results: List<LookupResult>, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        val context = LocalContext.current
        val scope = rememberCoroutineScope()
        val density = LocalDensity.current
        BoxWithConstraints(Modifier.fillMaxWidth().padding(bottom = 16.dp), contentAlignment = Alignment.TopCenter) {
            val widthPx = with(density) { minOf(maxWidth, 656.dp).roundToPx() }
            val popup = remember(results, widthPx) {
                lateinit var p: EntryPopup
                p = EntryPopup(
                    context, results, AddState.CHECKING,
                    onAdd = { r ->
                        scope.launch {
                            val ok = host.ankiAdd(r, entry, index)
                            if (p.current() === r) p.setAddState(if (ok) AddState.ADDED else AddState.UNAVAILABLE, if (ok) null else "Add failed")
                        }
                    },
                    widthOverridePx = widthPx, maxHeightFraction = 0.5f,
                    audio = host.audio, audioScope = scope, isKnown = host.known::isKnown,
                )
                p.onClose = onDismiss
                p
            }
            LaunchedEffect(popup) {
                suspend fun check(r: LookupResult) {
                    val (state, label) = host.ankiState(r)
                    if (popup.current() === r) popup.setAddState(state, label)
                }
                popup.onIndexChanged = { r ->
                    popup.setAddState(AddState.CHECKING)
                    scope.launch { check(r) }
                }
                check(popup.current())
            }
            key(popup) { AndroidView(factory = { popup.view }) }
        }
    }
}

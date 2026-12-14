package app.shiori.backlog.ui

import app.shiori.grammar.ui.GrammarSheet
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.AssistChip
import androidx.compose.foundation.lazy.itemsIndexed
import android.database.sqlite.SQLiteException
import android.util.Log
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.width
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.foundation.Image
import kotlinx.coroutines.delay
import app.shiori.book.openTranslator
import app.shiori.book.copyToClipboard
import app.shiori.book.TranslatorLaunch
import app.shiori.book.NO_TRANSLATOR_MESSAGE
import app.shiori.backlog.wordRanges
import app.shiori.backlog.togglePick
import app.shiori.backlog.pickedText
import app.shiori.backlog.Pick
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.draw.drawBehind
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.material3.BottomAppBar
import androidx.activity.compose.BackHandler
import app.shiori.backlog.waveformPeaks
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.Canvas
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
import androidx.compose.ui.unit.isSpecified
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

private const val SCREENSHOT_WIDTH_PX = 1000
private const val FULL_WIDTH_PX = 1920
/** Bars in a card's waveform. */
private const val WAVE_BARS = 48

internal fun noMatchMessage(hasDictionary: Boolean): String =
    if (hasDictionary) "No dictionary entry for this word." else "No dictionaries installed. Add one in Settings › Dictionaries."

/** The saved lines newest first, each with its screenshot, voice clip and tappable text. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BacklogScreen(host: BacklogHost, onBack: () -> Unit) {
    val entries by host.entries.collectAsStateWithLifecycle()
    val recordsAudio by host.recordsAudio.collectAsStateWithLifecycle()
    var confirmClear by rememberSaveable { mutableStateOf(false) }
    var tappedId by rememberSaveable { mutableStateOf<Long?>(null) }
    var tappedIndex by rememberSaveable { mutableIntStateOf(-1) }
    var fullScreenId by rememberSaveable { mutableStateOf<Long?>(null) }
    var picks by rememberSaveable(stateSaver = PicksSaver) { mutableStateOf(emptyList<Pick>()) }
    var copied by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    var results by remember { mutableStateOf<List<LookupResult>>(emptyList()) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val tapped = entries.firstOrNull { it.id == tappedId }
    val fullScreen = entries.firstOrNull { it.id == fullScreenId }
    DisposableEffect(host) { onDispose { host.player.stop() } }

    LaunchedEffect(tapped?.id, tapped?.text, tappedIndex) {
        results = emptyList()
        if (tapped == null || tappedIndex < 0) return@LaunchedEffect
        val found = try {
            withContext(Dispatchers.IO) { host.lookup(tapped.text, tappedIndex) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: SQLiteException) {
            Log.e(LOG_TAG, "looking up a backlog word failed", e)
            emptyList()
        }
        if (found.isNotEmpty()) {
            results = found
            return@LaunchedEffect
        }
        val hasDictionary = withContext(Dispatchers.IO) { host.hasDictionary() }
        tappedIndex = -1
        snackbar.currentSnackbarData?.dismiss()
        snackbar.showSnackbar(noMatchMessage(hasDictionary))
    }

    BackHandler(enabled = picks.isNotEmpty()) { picks = emptyList() }
    LaunchedEffect(copied) {
        if (!copied) return@LaunchedEffect
        delay(COPIED_SHOWN_MS)
        copied = false
    }

    Scaffold(
        bottomBar = {
            if (picks.isNotEmpty()) {
                PickBar(
                    count = picks.size, copied = copied,
                    onTranslate = {
                        if (openTranslator(context, pickedText(picks, entries)) == TranslatorLaunch.NoTranslator) {
                            scope.launch { snackbar.currentSnackbarData?.dismiss(); snackbar.showSnackbar(NO_TRANSLATOR_MESSAGE) }
                        }
                    },
                    onCopy = { copyToClipboard(context, pickedText(picks, entries)); copied = true },
                    onClose = { picks = emptyList() },
                )
            }
        },
        topBar = {
            TopAppBar(
                title = { Text("Backlog", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.focusRing(CircleShape)) {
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
        snackbarHost = { SnackbarHost(snackbar) },
    ) { inner ->
        val margin = screenMargin()
        Box(Modifier.fillMaxSize().padding(inner), contentAlignment = Alignment.TopCenter) {
            Column(Modifier.widthIn(max = 640.dp + margin * 2).fillMaxWidth()) {
                if (!recordsAudio) AudioHint(Modifier.padding(horizontal = margin, vertical = 8.dp))
                if (entries.isEmpty()) {
                    Box(Modifier.fillMaxSize().padding(margin), contentAlignment = Alignment.Center) {
                        Text(
                            "Lines from the game appear here while a session runs.",
                            style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    BacklogList(
                        host, entries, margin,
                        tappedId = tapped?.id, tappedIndex = tappedIndex, matched = results.firstOrNull()?.matched?.length ?: 0,
                        picks = picks,
                        onTap = { entry, at ->
                            if (picks.isNotEmpty()) picks = togglePick(picks, entry, at)
                            else { tappedId = entry.id; tappedIndex = at }
                        },
                        onHold = { entry, at ->
                            if (picks.none { it.entryId == entry.id && it.start <= at && at < it.end }) {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                tappedIndex = -1
                                picks = togglePick(picks, entry, at)
                            }
                        },
                        onOpenScreenshot = { fullScreenId = it.id },
                    )
                }
            }
        }
    }

    if (fullScreen != null) FullScreenshot(host, fullScreen) { fullScreenId = null }
    if (tapped != null && results.isNotEmpty()) EntrySheet(host, tapped, tappedIndex, results) { tappedIndex = -1 }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Clear the backlog?") },
            text = { Text("Deletes all ${entries.size} lines and their screenshots.") },
            confirmButton = {
                TextButton(onClick = { confirmClear = false; picks = emptyList(); host.clear() }, modifier = Modifier.focusRing(CircleShape)) { Text("Clear") }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }, modifier = Modifier.focusRing(CircleShape)) { Text("Cancel") }
            },
        )
    }
}

@Composable
private fun AudioHint(modifier: Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(painterResource(R.drawable.ic_info), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            "Voice clips are saved while Record game audio is on (Play tab).",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun BacklogList(
    host: BacklogHost,
    entries: List<BacklogEntry>,
    margin: Dp,
    tappedId: Long?,
    tappedIndex: Int,
    matched: Int,
    picks: List<Pick>,
    onTap: (BacklogEntry, Int) -> Unit,
    onHold: (BacklogEntry, Int) -> Unit,
    onOpenScreenshot: (BacklogEntry) -> Unit,
) {
    // One voice plays at a time; the list knows which, so only that card shows its progress.
    var playingId by remember { mutableStateOf<Long?>(null) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = margin, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item(key = "hint") {
            Text(
                "Tap a word to look it up. Long-press a sentence to pick sentences to translate.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        itemsIndexed(entries, key = { _, e -> e.id }) { i, entry ->
            val own = entry.id == tappedId
            BacklogCard(
                host, entry, before = entries.getOrNull(i + 1)?.text,
                highlightStart = if (own) tappedIndex else -1, highlightLength = if (own) matched else 0,
                playing = playingId == entry.id,
                onPlayingChange = { on -> playingId = if (on) entry.id else playingId.takeIf { it != entry.id } },
                picked = picks.filter { it.entryId == entry.id },
                onTap = { onTap(entry, it) }, onHold = { onHold(entry, it) }, onOpenScreenshot = { onOpenScreenshot(entry) },
            )
        }
    }
}

/** A clip's loudness as bars and its length, for the card's waveform. */
private class ClipWave(val peaks: FloatArray, val durationMs: Long)

/**
 * One line: the screenshot fills the left column (its own aspect ratio, at most 40% of the window high); the sentence
 * sits on the right with the voice clip under it, a play button, the clip's waveform filling as it plays (tapping it
 * plays too) and the button to adjust the cut, then the button for the line's grammar. [before] is the line the game
 * showed before this one.
 */
@Composable
private fun BacklogCard(
    host: BacklogHost,
    entry: BacklogEntry,
    before: String?,
    highlightStart: Int,
    highlightLength: Int,
    playing: Boolean,
    onPlayingChange: (Boolean) -> Unit,
    picked: List<Pick>,
    onTap: (Int) -> Unit,
    onHold: (Int) -> Unit,
    onOpenScreenshot: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    var adjusting by rememberSaveable(entry.id) { mutableStateOf(false) }
    var explaining by rememberSaveable(entry.id) { mutableStateOf(false) }
    val currentOnTap by rememberUpdatedState(onTap)
    val currentOnHold by rememberUpdatedState(onHold)
    val highlight = MaterialTheme.colorScheme.primaryContainer
    val pickColor = MaterialTheme.colorScheme.secondaryContainer
    val text = remember(entry.text, highlightStart, highlightLength, highlight, picked, pickColor) {
        highlighted(entry.text, picked.map { it.start until it.end }, pickColor, highlightStart, highlightLength, highlight)
    }
    val words by produceState(emptyList<IntRange>(), entry.text) {
        value = try {
            withContext(Dispatchers.IO) {
                wordRanges(entry.text) { i -> host.lookup(entry.text, i).firstOrNull()?.matched?.length ?: 0 }
            }
        } catch (e: SQLiteException) {
            Log.e(LOG_TAG, "finding the words of a backlog line failed", e)
            emptyList()
        }
    }
    val underline = MaterialTheme.colorScheme.outline
    val maxImageHeight = with(LocalDensity.current) { (LocalWindowInfo.current.containerSize.height * 0.4f).toDp() }
    val image by produceState<ImageBitmap?>(null, entry.id, entry.updatedAt) {
        value = host.screenshot(entry, SCREENSHOT_WIDTH_PX)?.asImageBitmap()
    }
    val wave by produceState<ClipWave?>(null, entry.id, entry.hasAudio, entry.clipFromMs, entry.clipToMs) {
        value = host.loadClip(entry)?.let { d ->
            withContext(Dispatchers.Default) { ClipWave(waveformPeaks(d.pcm, WAVE_BARS), d.pcm.size * 1000L / d.sampleRate) }
        }
    }
    val progress = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(playing, wave) {
        val length = wave?.durationMs ?: 0L
        if (!playing || length <= 0L) return@LaunchedEffect
        val start = withFrameNanos { it }
        while (true) {
            val elapsedMs = (withFrameNanos { it } - start) / 1_000_000L
            if (elapsedMs >= length) break
            progress.floatValue = elapsedMs.toFloat() / length
        }
        progress.floatValue = 0f
        onPlayingChange(false)
    }
    fun togglePlay() {
        if (playing) {
            host.player.stop()
            progress.floatValue = 0f
            onPlayingChange(false)
        } else {
            scope.launch {
                val bytes = host.audioBytes(entry) ?: return@launch
                progress.floatValue = 0f
                if (host.player.play(bytes)) onPlayingChange(true)
            }
        }
    }
    if (adjusting) ClipSheet(host, entry) { adjusting = false }
    if (explaining) GrammarSheet(entry.text, before, host.explainGrammar, host.openTranslationSettings) { explaining = false }
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
        BoxWithConstraints(Modifier.fillMaxWidth().padding(12.dp)) {
            val gap = 12.dp
            val aspect = image?.let { it.width.toFloat() / it.height } ?: (16f / 9f)
            val leftWidth = minOf((maxWidth - gap) * (if (maxWidth < 360.dp) 0.4f else 0.5f), maxImageHeight * aspect)
            Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                ScreenshotImage(
                    image,
                    Modifier.width(leftWidth).aspectRatio(aspect).clip(MaterialTheme.shapes.small)
                        .focusRing(MaterialTheme.shapes.small)
                        .clickable(onClickLabel = "View full screen", onClick = onOpenScreenshot),
                    ContentScale.Fit,
                )
                Column(Modifier.weight(1f)) {
                    Text(
                        text,
                        style = MaterialTheme.typography.titleMedium,
                        onTextLayout = { layout = it },
                        modifier = Modifier
                            .drawBehind { layout?.let { drawWordUnderlines(it, words, underline) } }
                            .pointerInput(entry.text) {
                                fun indexAt(pos: Offset) = layout?.getOffsetForPosition(pos)?.takeIf { it in entry.text.indices }
                                detectTapGestures(
                                    onLongPress = { pos -> indexAt(pos)?.let(currentOnHold) },
                                    onTap = { pos -> indexAt(pos)?.let(currentOnTap) },
                                )
                            },
                    )
                    if (entry.hasAudio || entry.hasSpan) {
                        Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (entry.hasAudio) {
                                IconButton(onClick = ::togglePlay, modifier = Modifier.focusRing(CircleShape)) {
                                    Icon(
                                        painterResource(if (playing) R.drawable.ic_stop else R.drawable.ic_volume_up),
                                        contentDescription = if (playing) "Stop voice" else "Play voice",
                                    )
                                }
                                ClipWaveform(
                                    wave?.peaks, if (playing) progress.floatValue else 0f,
                                    Modifier.weight(1f).height(32.dp).pointerInput(entry.id) { detectTapGestures { togglePlay() } },
                                )
                            } else {
                                Spacer(Modifier.weight(1f))
                            }
                            if (entry.hasSpan) {
                                IconButton(
                                    onClick = {
                                        if (playing) togglePlay()
                                        adjusting = true
                                    },
                                    modifier = Modifier.focusRing(CircleShape),
                                ) { Icon(painterResource(R.drawable.ic_content_cut), contentDescription = "Adjust voice clip") }
                            }
                        }
                    }
                    AssistChip(
                        onClick = { explaining = true },
                        label = { Text("Explain grammar") },
                        leadingIcon = {
                            Icon(painterResource(R.drawable.ic_auto_awesome), contentDescription = null, modifier = Modifier.size(AssistChipDefaults.IconSize))
                        },
                        modifier = Modifier.padding(top = 4.dp).focusRing(MaterialTheme.shapes.small),
                    )
                }
            }
        }
    }
}

/** Bars of [peaks] (none yet: an empty track), the first [progress] share in the primary colour. Decorative: the play button carries the meaning. */
@Composable
private fun ClipWaveform(peaks: FloatArray?, progress: Float, modifier: Modifier) {
    val played = MaterialTheme.colorScheme.primary
    val rest = MaterialTheme.colorScheme.outline
    Canvas(modifier) {
        val bars = peaks ?: return@Canvas
        if (bars.isEmpty()) return@Canvas
        val step = size.width / bars.size
        val barWidth = (step * 0.6f).coerceAtLeast(1f)
        val mid = size.height / 2f
        bars.forEachIndexed { i, peak ->
            val h = (peak.coerceIn(0f, 1f) * size.height).coerceAtLeast(2.dp.toPx())
            val x = i * step + (step - barWidth) / 2f
            val color = if ((i + 0.5f) / bars.size <= progress) played else rest
            drawRoundRect(color, Offset(x, mid - h / 2f), Size(barWidth, h), CornerRadius(barWidth / 2f))
        }
    }
}

@Composable
private fun FullScreenshot(host: BacklogHost, entry: BacklogEntry, onDismiss: () -> Unit) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black).focusRing(RectangleShape).clickable(onClick = onDismiss)) {
            Screenshot(host, entry, FULL_WIDTH_PX, Modifier.fillMaxSize(), ContentScale.Fit)
        }
    }
}

@Composable
private fun Screenshot(host: BacklogHost, entry: BacklogEntry, maxWidth: Int, modifier: Modifier, scale: ContentScale) {
    val image by produceState<ImageBitmap?>(null, entry.id, entry.updatedAt) {
        value = host.screenshot(entry, maxWidth)?.asImageBitmap()
    }
    ScreenshotImage(image, modifier, scale)
}

@Composable
private fun ScreenshotImage(shown: ImageBitmap?, modifier: Modifier, scale: ContentScale) {
    if (shown != null) {
        Image(shown, contentDescription = "Screenshot of the game", modifier = modifier, contentScale = scale)
    } else {
        Box(modifier.background(MaterialTheme.colorScheme.surfaceContainerHighest))
    }
}

/** [text] with the [picks] on a [pickColor] background and the looked-up word ([start], [length]) on [color]. */
private fun highlighted(
    text: String, picks: List<IntRange>, pickColor: Color, start: Int, length: Int, color: Color,
): AnnotatedString = buildAnnotatedString {
    append(text)
    for (p in picks) if (p.first in text.indices) addStyle(SpanStyle(background = pickColor), p.first, minOf(text.length, p.last + 1))
    if (start in text.indices && length > 0) addStyle(SpanStyle(background = color), start, minOf(text.length, start + length))
}

/** A dotted line under each of [words], broken where a word wraps and inset so neighbouring words stay apart: they can be tapped. */
private fun DrawScope.drawWordUnderlines(layout: TextLayoutResult, words: List<IntRange>, color: Color) {
    // Each end gives up a quarter of a character (at least 3dp), so neighbouring words show a clear gap.
    val fontSize = layout.layoutInput.style.fontSize
    val inset = maxOf(3.dp.toPx(), if (fontSize.isSpecified) fontSize.toPx() * 0.25f else 0f)
    val effect = PathEffect.dashPathEffect(floatArrayOf(1.dp.toPx(), 3.dp.toPx()))
    val stroke = 1.5.dp.toPx()
    for (w in words) {
        if (w.last >= layout.layoutInput.text.length) continue
        for (line in layout.getLineForOffset(w.first)..layout.getLineForOffset(w.last)) {
            val from = maxOf(w.first, layout.getLineStart(line))
            val to = minOf(w.last, layout.getLineEnd(line, visibleEnd = true) - 1)
            if (to < from) continue
            val left = layout.getBoundingBox(from).left + inset
            val right = layout.getBoundingBox(to).right - inset
            if (right <= left) continue
            val y = layout.getLineBaseline(line) + 3.dp.toPx()
            drawLine(color, Offset(left, y), Offset(right, y), stroke, StrokeCap.Round, pathEffect = effect)
        }
    }
}

/** The bar shown while sentences are picked: how many, Translate (the phone's translator), Copy, and stop picking. */
@Composable
private fun PickBar(count: Int, copied: Boolean, onTranslate: () -> Unit, onCopy: () -> Unit, onClose: () -> Unit) {
    BottomAppBar {
        Text(
            when { copied -> "Copied"; count == 1 -> "1 sentence"; else -> "$count sentences" },
            style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(start = 16.dp).weight(1f),
        )
        TextButton(onClick = onTranslate, modifier = Modifier.focusRing(CircleShape)) {
            Icon(painterResource(R.drawable.ic_translate), contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("Translate")
        }
        TextButton(onClick = onCopy, modifier = Modifier.focusRing(CircleShape)) {
            Icon(painterResource(R.drawable.ic_content_copy), contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("Copy")
        }
        IconButton(onClick = onClose, modifier = Modifier.focusRing(CircleShape)) {
            Icon(painterResource(R.drawable.ic_close), contentDescription = "Stop picking")
        }
    }
}

/** Picks survive rotation as flat (entry id, start, end) triples. */
private val PicksSaver = listSaver<List<Pick>, Long>(
    save = { ps -> ps.flatMap { listOf(it.entryId, it.start.toLong(), it.end.toLong()) } },
    restore = { xs -> xs.chunked(3) { Pick(it[0], it[1].toInt(), it[2].toInt()) } },
)

/** How long the bar says "Copied" before showing the count again. */
private const val COPIED_SHOWN_MS = 1_200L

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

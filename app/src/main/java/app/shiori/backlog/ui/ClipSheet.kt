package app.shiori.backlog.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import app.shiori.backlog.BacklogEntry
import app.shiori.backlog.ClipSpan
import app.shiori.backlog.pcmToWav
import app.shiori.backlog.waveformPeaks
import app.shiori.ui.focusRing
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.roundToInt

private const val BARS = 240
private const val MIN_SELECTION_MS = 300L

private enum class Handle { START, END }

/** Re-cutting the voice clip of [entry] by hand on the waveform of the sound around its line. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ClipSheet(host: BacklogHost, entry: BacklogEntry, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    var loadFailed by rememberSaveable { mutableStateOf(false) }
    val loaded by produceState<ClipSpan?>(null, entry.id) {
        value = host.loadSpan(entry.id)
        if (value == null) loadFailed = true
    }
    var from by rememberSaveable { mutableIntStateOf(-1) }
    var to by rememberSaveable { mutableIntStateOf(-1) }
    var saving by remember { mutableStateOf(false) }
    var saveFailed by remember { mutableStateOf(false) }
    var playing by remember { mutableStateOf(false) }
    val playhead = remember { mutableFloatStateOf(0f) }
    val span = loaded
    if (span != null && from < 0) {
        from = span.from
        to = span.to
    }
    DisposableEffect(host) { onDispose { host.player.stop() } }

    fun stopPlaying() {
        if (playing) host.player.stop()
        playing = false
    }

    LaunchedEffect(playing) {
        if (!playing || span == null) return@LaunchedEffect
        val start = withFrameNanos { it }
        val firstSample = from
        val length = (to - from).toLong()
        while (true) {
            val elapsedMs = (withFrameNanos { it } - start) / 1_000_000L
            val played = elapsedMs * span.sampleRate / 1000
            if (played >= length) break
            playhead.floatValue = (firstSample + played).toFloat()
        }
        playing = false
    }

    ModalBottomSheet(onDismissRequest = { stopPlaying(); onDismiss() }) {
        Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Adjust voice clip", style = MaterialTheme.typography.titleLarge)
            if (span == null) {
                Text(
                    if (loadFailed) "The sound around this line can't be read." else "Loading…",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.height(112.dp),
                )
            } else {
                val minSamples = (MIN_SELECTION_MS * span.sampleRate / 1000).toInt().coerceAtMost(span.pcm.size)
                Waveform(
                    span, from, to, if (playing) playhead.floatValue else null,
                    onChange = { f, t -> stopPlaying(); from = f; to = t; saveFailed = false },
                    minSamples = minSamples,
                )
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                    Text(
                        "${seconds(from, span.sampleRate)} – ${seconds(to, span.sampleRate)}",
                        style = MaterialTheme.typography.bodyLarge,
                    )
                    FilledTonalButton(
                        onClick = {
                            if (playing) {
                                stopPlaying()
                            } else {
                                scope.launch {
                                    val wav = withContext(Dispatchers.Default) { pcmToWav(span.pcm.copyOfRange(from, to), span.sampleRate) }
                                    playhead.floatValue = from.toFloat()
                                    playing = host.player.play(wav)
                                }
                            }
                        },
                        modifier = Modifier.focusRing(CircleShape),
                    ) { Text(if (playing) "Stop" else "Play") }
                }
                if (saveFailed) {
                    Text("The clip wasn't saved.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(
                        onClick = {
                            stopPlaying()
                            from = span.autoFrom ?: from
                            to = span.autoTo ?: to
                        },
                        enabled = span.autoFrom != null && span.autoTo != null,
                        modifier = Modifier.focusRing(CircleShape),
                    ) { Text("Reset") }
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = { stopPlaying(); onDismiss() }, modifier = Modifier.focusRing(CircleShape)) { Text("Cancel") }
                    Button(
                        onClick = {
                            stopPlaying()
                            saving = true
                            scope.launch {
                                val ok = host.saveClip(entry.id, from, to)
                                saving = false
                                if (ok) onDismiss() else saveFailed = true
                            }
                        },
                        enabled = !saving && to - from >= minSamples,
                        modifier = Modifier.focusRing(CircleShape),
                    ) { Text("Save") }
                }
            }
        }
    }
}

private fun seconds(sample: Int, rate: Int): String = "%.1f s".format(sample.toFloat() / rate)

/** The span's loudness as bars, the selection shaded and a handle at each edge that can be dragged (48dp wide to grab). */
@Composable
private fun Waveform(span: ClipSpan, from: Int, to: Int, playhead: Float?, onChange: (Int, Int) -> Unit, minSamples: Int) {
    val peaks = remember(span) { waveformPeaks(span.pcm, BARS) }
    val currentFrom by rememberUpdatedState(from)
    val currentTo by rememberUpdatedState(to)
    val onChangeNow by rememberUpdatedState(onChange)
    val bar = MaterialTheme.colorScheme.onSurfaceVariant
    val selection = MaterialTheme.colorScheme.primary
    val cursor = MaterialTheme.colorScheme.tertiary
    val track = MaterialTheme.colorScheme.surfaceContainerHighest
    val total = span.pcm.size
    Canvas(
        Modifier
            .fillMaxWidth()
            .height(112.dp)
            .pointerInput(span) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val grab = 24.dp.toPx()
                    fun x(sample: Int) = sample.toFloat() / total * size.width
                    val toStart = abs(down.position.x - x(currentFrom))
                    val toEnd = abs(down.position.x - x(currentTo))
                    val handle = when {
                        toStart <= grab && toStart <= toEnd -> Handle.START
                        toEnd <= grab -> Handle.END
                        else -> return@awaitEachGesture
                    }
                    down.consume()
                    drag(down.id) { change ->
                        change.consume()
                        val sample = (change.position.x / size.width * total).roundToInt()
                        when (handle) {
                            Handle.START -> onChangeNow(sample.coerceIn(0, currentTo - minSamples), currentTo)
                            Handle.END -> onChangeNow(currentFrom, sample.coerceIn(currentFrom + minSamples, total))
                        }
                    }
                }
            },
    ) {
        fun x(sample: Float) = sample / total * size.width
        drawRect(track, size = size)
        drawRect(selection.copy(alpha = 0.25f), Offset(x(from.toFloat()), 0f), Size(x(to.toFloat()) - x(from.toFloat()), size.height))
        val slot = size.width / peaks.size
        peaks.forEachIndexed { i, p ->
            val h = (p * size.height * 0.9f).coerceAtLeast(2.dp.toPx())
            val inside = (i + 0.5f) * slot in x(from.toFloat())..x(to.toFloat())
            drawRect(
                if (inside) selection else bar,
                Offset(i * slot + slot * 0.15f, (size.height - h) / 2), Size(slot * 0.7f, h),
            )
        }
        for (edge in listOf(from, to)) {
            val ex = x(edge.toFloat())
            drawRect(selection, Offset(ex - 2.dp.toPx(), 0f), Size(4.dp.toPx(), size.height))
            drawCircle(selection, 8.dp.toPx(), Offset(ex, size.height / 2))
        }
        playhead?.let { drawRect(cursor, Offset(x(it) - 1.dp.toPx(), 0f), Size(2.dp.toPx(), size.height)) }
    }
}

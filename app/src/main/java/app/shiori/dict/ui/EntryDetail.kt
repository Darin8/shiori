package app.shiori.dict.ui

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import app.shiori.dict.LookupResult
import app.shiori.overlay.AddState
import app.shiori.overlay.EntryPopup
import app.shiori.ui.screenMargin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class OpenEntry(val expression: String, val reading: String, val inflection: List<String> = emptyList())

/** The full entry: the same popup view as the overlay and the reader, sized to the page, with the Anki Add button. */
@Composable
internal fun EntryDetailBody(host: DictionaryHost, open: OpenEntry, onClose: () -> Unit, modifier: Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val results by produceState<List<LookupResult>?>(null, open) {
        value = null
        value = withContext(Dispatchers.IO) { host.entryResults(open.expression, open.reading, open.inflection) }
    }
    BoxWithConstraints(modifier, contentAlignment = Alignment.TopStart) {
        val res = results
        val density = LocalDensity.current
        val margin = screenMargin()
        when {
            res == null -> CircularProgressIndicator(Modifier.align(Alignment.Center))
            res.isEmpty() -> Text(
                "“${open.expression}” is not in your enabled dictionaries any more.",
                style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(margin),
            )
            else -> {
                // The popup's own 8dp shadow padding sits inside its width.
                val widthPx = with(density) { minOf(maxWidth - (margin - 8.dp) * 2, 656.dp).roundToPx() }
                val heightPx = with(density) { maxHeight.roundToPx() }
                val popup = remember(res, widthPx) {
                    lateinit var p: EntryPopup
                    p = EntryPopup(
                        context, res, AddState.CHECKING,
                        onAdd = { r ->
                            scope.launch {
                                val ok = host.ankiAdd(r)
                                if (p.current() === r) p.setAddState(if (ok) AddState.ADDED else AddState.UNAVAILABLE, if (ok) null else "Add failed")
                            }
                        },
                        widthOverridePx = widthPx, maxHeightFraction = 1f,
                        audio = host.audio, audioScope = scope, isKnown = host.known::isKnown,
                    )
                    p.onClose = onClose
                    p
                }
                LaunchedEffect(popup) {
                    suspend fun check(r: LookupResult) {
                        val (s, label) = host.ankiState(r)
                        if (popup.current() === r) popup.setAddState(s, label)
                    }
                    popup.onIndexChanged = { r ->
                        popup.setAddState(AddState.CHECKING)
                        scope.launch { check(r) }
                    }
                    check(popup.current())
                }
                val gamepad = remember { FocusRequester() }
                LaunchedEffect(popup) { try { gamepad.requestFocus() } catch (e: IllegalStateException) { } }
                AndroidView(
                    factory = { popup.view },
                    update = { popup.limitHeight(heightPx) },
                    modifier = Modifier
                        .padding(start = margin - 8.dp)
                        .focusRequester(gamepad)
                        .onPreviewKeyEvent { e -> e.type == KeyEventType.KeyDown && popup.onKey(e.nativeKeyEvent.keyCode) }
                        .focusable()
                )
            }
        }
    }
}

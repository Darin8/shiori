package app.shiori.dict.ui

import android.database.sqlite.SQLiteException
import android.util.Log
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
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
import app.shiori.LOG_TAG
import app.shiori.dict.KanjiSection as KanjiData
import app.shiori.dict.LookupResult
import app.shiori.dict.conjugations
import app.shiori.overlay.AddState
import app.shiori.overlay.EntryPopup
import app.shiori.ui.screenMargin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class OpenEntry(val expression: String, val reading: String, val inflection: List<String> = emptyList())

/** The kanji of the current entry: loading, loaded (null when it has none), or failed. */
private sealed interface KanjiLoad {
    data object Loading : KanjiLoad
    data class Loaded(val section: KanjiData) : KanjiLoad
    data object Failed : KanjiLoad
}

/** Scrolled past the header this far, the Anki button floats over the page. */
private val HEADER_HEIGHT = 96.dp

/**
 * The entry page: the popup view (header, meanings, other spellings) with the conjugations and the kanji below it, all
 * in one scroll. The popup's Add button sits in its header; once that scrolls away a floating Add button takes over.
 */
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
                var current by remember(res) { mutableStateOf(res.first()) }
                var addState by remember(res) { mutableStateOf(AddState.CHECKING) }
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
                        audio = host.audio, audioScope = scope, pageLayout = true, isKnown = host.known::isKnown,
                    )
                    p.onClose = onClose
                    p
                }
                LaunchedEffect(popup) {
                    suspend fun check(r: LookupResult) {
                        val (s, label) = host.ankiState(r)
                        if (popup.current() === r) popup.setAddState(s, label)
                    }
                    popup.onAddStateChanged = { addState = it }
                    popup.onIndexChanged = { r ->
                        current = r
                        popup.setAddState(AddState.CHECKING)
                        scope.launch { check(r) }
                    }
                    current = popup.current()
                    check(popup.current())
                }
                val kanji by produceState<KanjiLoad>(KanjiLoad.Loading, current.entry.expression) {
                    value = KanjiLoad.Loading
                    value = withContext(Dispatchers.IO) {
                        try {
                            KanjiLoad.Loaded(host.kanji(current.entry.expression))
                        } catch (e: SQLiteException) {
                            Log.e(LOG_TAG, "kanji lookup failed", e)
                            KanjiLoad.Failed
                        }
                    }
                }
                val conjugations = remember(current) { current.conjugations() }
                val gamepad = remember { FocusRequester() }
                LaunchedEffect(popup) { try { gamepad.requestFocus() } catch (e: IllegalStateException) { } }
                val scroll = rememberScrollState()
                val headerPassed by remember { derivedStateOf { scroll.value > with(density) { HEADER_HEIGHT.toPx() } } }
                val cardWidth = with(density) { widthPx.toDp() } - 16.dp

                Column(Modifier.matchParentSize().verticalScroll(scroll)) {
                    AndroidView(
                        factory = { popup.view },
                        modifier = Modifier
                            .padding(start = margin - 8.dp)
                            .focusRequester(gamepad)
                            .onPreviewKeyEvent { e -> e.type == KeyEventType.KeyDown && popup.onKey(e.nativeKeyEvent.keyCode) }
                            .focusable()
                    )
                    Column(
                        Modifier.padding(start = margin, top = 4.dp, bottom = 96.dp).width(cardWidth),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        if (conjugations.isNotEmpty()) ConjugationSection(current.entry.expression, conjugations)
                        when (val k = kanji) {
                            KanjiLoad.Loading -> Unit
                            KanjiLoad.Failed -> Text(
                                "Couldn't load the kanji data.",
                                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error,
                            )
                            is KanjiLoad.Loaded -> if (k.section.cards.isNotEmpty()) {
                                KanjiCards(k.section.cards, k.section.hasStrokeData, k.section.hasKanjiData, host.onAddDictionary)
                            }
                        }
                    }
                }
                if (headerPassed && addState != AddState.UNAVAILABLE) {
                    val label = when (addState) {
                        AddState.READY -> "Add to Anki"
                        AddState.ADDING -> "Adding"
                        AddState.DUPLICATE -> "In Anki"
                        AddState.ADDED -> "Added"
                        else -> "…"
                    }
                    Box(Modifier.matchParentSize().padding(end = margin, bottom = 16.dp), contentAlignment = Alignment.BottomEnd) {
                        ExtendedFloatingActionButton(onClick = { if (addState == AddState.READY) popup.pressAdd() }) { Text(label) }
                    }
                }
            }
        }
    }
}

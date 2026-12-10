package app.shiori.dict.ui

import android.database.SQLException
import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.shiori.LOG_TAG
import app.shiori.R
import app.shiori.dict.HitSummary
import app.shiori.dict.QueryKind
import app.shiori.dict.SearchHit
import app.shiori.dict.classifyQuery
import app.shiori.ui.focusRing
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext

/**
 * The Dictionary tab's results and entry for [text] selected in another app, in a card over a scrim; a tap outside the
 * card calls [onDismiss]. [host] searches [text] itself and adds cards with it as their sentence.
 */
@Composable
fun SelectionLookup(host: DictionaryHost, text: String, onDismiss: () -> Unit) {
    var open by rememberSaveable(stateSaver = OpenEntrySaver) { mutableStateOf<OpenEntry?>(null) }
    BackHandler(enabled = open != null) { open = null }
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.4f))
            .pointerInput(Unit) { detectTapGestures { onDismiss() } }
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            shape = MaterialTheme.shapes.extraLarge,
            modifier = Modifier
                .widthIn(max = 560.dp)
                .fillMaxWidth()
                .fillMaxHeight(0.7f)
                .pointerInput(Unit) { detectTapGestures { } },
        ) {
            Column(Modifier.fillMaxSize()) {
                Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        open?.expression ?: text, style = MaterialTheme.typography.titleMedium, maxLines = 1,
                        overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(vertical = 12.dp),
                    )
                    IconButton(onClick = onDismiss, modifier = Modifier.focusRing(CircleShape)) {
                        Icon(painterResource(R.drawable.ic_close), contentDescription = "Close")
                    }
                }
                val o = open
                if (o != null) EntryDetailBody(host, o, { open = null }, Modifier.weight(1f).fillMaxWidth())
                else SelectionResults(host, text, onOpen = { open = OpenEntry(it.expression, it.reading, it.inflection) }, Modifier.weight(1f).fillMaxWidth())
            }
        }
    }
}

@Composable
private fun SelectionResults(host: DictionaryHost, text: String, onOpen: (SearchHit) -> Unit, modifier: Modifier) {
    val percent by host.indexPercent.collectAsState()
    val known by host.known.words.collectAsState()
    val ready = percent == 100
    val enabled by produceState<Int?>(null) { value = withContext(Dispatchers.IO) { host.enabledCount() } }
    var hits by remember { mutableStateOf<List<SearchHit>?>(null) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { host.startIndex() }
    LaunchedEffect(text, ready, enabled) {
        if ((enabled ?: 0) == 0) return@LaunchedEffect
        try {
            hits = withContext(Dispatchers.IO) {
                val job = coroutineContext[Job]
                host.search(text, ready) { job?.isActive == false }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: SQLException) {
            Log.e(LOG_TAG, "looking up the selection failed", e)
            failed = true
        }
    }
    val summaries = remember { mutableStateMapOf<String, HitSummary>() }
    Box(modifier) {
        when {
            enabled == null -> Unit
            enabled == 0 -> NoDictionary(host.onAddDictionary)
            failed -> Text(
                "The lookup failed.", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
            )
            else -> ResultsPane(
                hits = hits, hitsFor = text, query = text, shown = PAGE, state = rememberLazyListState(), summaries = summaries,
                describe = { h -> withContext(Dispatchers.IO) { host.describe(h) } },
                percent = if (classifyQuery(text) == QueryKind.LATIN && percent in 0..99) percent else null,
                selected = null, known = known, onOpen = onOpen,
            )
        }
    }
}

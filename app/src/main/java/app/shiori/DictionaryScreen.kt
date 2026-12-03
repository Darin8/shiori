package app.shiori

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import app.shiori.dict.HitSummary
import app.shiori.dict.LookupResult
import app.shiori.dict.QueryKind
import app.shiori.dict.SearchHit
import app.shiori.dict.classifyQuery
import app.shiori.overlay.AddState
import app.shiori.overlay.EntryPopup
import app.shiori.ui.LocalContentInsets
import app.shiori.ui.ScreenTopBar
import app.shiori.ui.focusRing
import app.shiori.ui.screenMargin
import app.shiori.ui.windowWidthDp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What the Dictionary destination needs from the activity. The search and Anki functions block: they run on Dispatchers.IO. */
class DictionaryHost(
    val search: (query: String, englishReady: Boolean, cancelled: () -> Boolean) -> List<SearchHit>,
    val describe: (SearchHit) -> HitSummary,
    val entryResults: (expression: String, reading: String) -> List<LookupResult>,
    val enabledCount: () -> Int,
    /** Progress of the English index: -1 not checked yet, 0..99 building, 100 ready. */
    val indexPercent: StateFlow<Int>,
    val startIndex: () -> Unit,
    val loadHistory: () -> List<String>,
    val saveHistory: (List<String>) -> Unit,
    val ankiState: (LookupResult) -> Pair<AddState, String?>,
    val ankiAdd: (LookupResult) -> Boolean,
    val onAddDictionary: () -> Unit,
)

private const val TWO_PANE_DP = 840
private const val PAGE = 50
private const val HISTORY_MAX = 20

private data class OpenEntry(val expression: String, val reading: String)

private val OpenEntrySaver = listSaver<OpenEntry?, String>(
    save = { if (it == null) emptyList() else listOf(it.expression, it.reading) },
    restore = { if (it.size == 2) OpenEntry(it[0], it[1]) else null },
)

/** The last results, kept for the process so a rotation or fold shows the list at once and the scroll position holds. */
private class Cached(val query: String, val englishReady: Boolean, val hits: List<SearchHit>)
private var lastResults: Cached? = null

private fun SearchHit.key() = "$expression\u0000$reading"

/**
 * The Dictionary destination: a search field (Japanese, romaji or English), recent searches while it is empty, the
 * ranked results, and the full entry (the popup view of the overlay and reader) as a detail page, beside the list from
 * 840dp. [focusRequest] is set when the tab was opened from the navigation: the field takes focus (keyboard up) and
 * [onFocusHandled] clears it.
 */
@Composable
fun DictionaryScreen(host: DictionaryHost, focusRequest: Boolean, onFocusHandled: () -> Unit) {
    val wide = windowWidthDp() >= TWO_PANE_DP
    var query by rememberSaveable { mutableStateOf("") }
    var open by rememberSaveable(stateSaver = OpenEntrySaver) { mutableStateOf<OpenEntry?>(null) }
    val percent by host.indexPercent.collectAsState()
    val ready = percent == 100
    val q = query.trim()

    val enabled by produceState<Int?>(null) { value = withContext(Dispatchers.IO) { host.enabledCount() } }
    val history = remember { mutableStateListOf<String>().apply { addAll(host.loadHistory()) } }
    fun addRecent(text: String) {
        val t = text.trim()
        if (t.isEmpty()) return
        history.removeAll { it.equals(t, ignoreCase = true) }
        history.add(0, t)
        while (history.size > HISTORY_MAX) history.removeAt(history.size - 1)
        host.saveHistory(history.toList())
    }

    // Results: the query settles for 250 ms, then the search runs off the main thread; older answers are dropped.
    val cached = lastResults?.takeIf { it.query == q && it.englishReady == ready }
    var hits by remember { mutableStateOf(cached?.hits) }
    var hitsFor by remember { mutableStateOf(if (cached != null) q else "") }
    LaunchedEffect(Unit) { host.startIndex() }
    LaunchedEffect(q, ready, enabled) {
        if (q.isEmpty()) { hits = null; hitsFor = ""; return@LaunchedEffect }
        if (enabled == null || enabled == 0) return@LaunchedEffect
        val hit = lastResults
        if (hit != null && hit.query == q && hit.englishReady == ready) { hits = hit.hits; hitsFor = q; return@LaunchedEffect }
        delay(250)
        val found = withContext(Dispatchers.IO) {
            val job = coroutineContext[Job]
            host.search(q, ready) { job?.isActive == false }
        }
        lastResults = Cached(q, ready, found)
        hits = found
        hitsFor = q
    }
    // A search counts as recent when the user stops typing for 2 s with results showing.
    LaunchedEffect(hitsFor, hits) {
        if (hitsFor.isNotEmpty() && hitsFor == q && !hits.isNullOrEmpty()) {
            delay(2000)
            addRecent(q)
        }
    }

    val listState = rememberLazyListState()
    val historyState = rememberLazyListState()
    var shown by rememberSaveable(hitsFor) { mutableStateOf(PAGE) }
    var scrolledFor by remember { mutableStateOf(hitsFor) }
    LaunchedEffect(hitsFor) {
        if (scrolledFor != hitsFor) { scrolledFor = hitsFor; listState.scrollToItem(0) }
    }
    LaunchedEffect(listState, hits) {
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }.collect { last ->
            if (last >= shown - 8 && shown < (hits?.size ?: 0)) shown += PAGE
        }
    }
    val summaries = remember { mutableStateMapOf<String, HitSummary>() }

    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(focusRequest) {
        if (focusRequest) {
            onFocusHandled()
            if (open == null || wide) {
                try { focus.requestFocus() } catch (e: IllegalStateException) { return@LaunchedEffect }
                keyboard?.show()
            }
        }
    }
    val focusManager = LocalFocusManager.current

    fun openEntry(hit: SearchHit) {
        addRecent(q)
        focusManager.clearFocus()
        open = OpenEntry(hit.expression, hit.reading)
    }

    val left: @Composable (Modifier) -> Unit = { modifier ->
        Column(modifier.imePadding()) {
            SearchField(
                query, { query = it }, onSearch = { addRecent(q); focusManager.clearFocus() }, focus,
                Modifier.padding(horizontal = screenMargin(), vertical = 8.dp).widthIn(max = 720.dp).fillMaxWidth().align(Alignment.CenterHorizontally),
            )
            Box(Modifier.weight(1f).fillMaxWidth()) {
                when {
                    enabled == null -> Unit
                    enabled == 0 -> NoDictionary(host.onAddDictionary)
                    q.isEmpty() -> HistoryPane(history, historyState, onPick = { query = it }, onEdit = { query = "$it " }, onClear = {
                        history.clear()
                        host.saveHistory(emptyList())
                    })
                    else -> ResultsPane(
                        hits = hits, hitsFor = hitsFor, query = q, shown = shown, state = listState, summaries = summaries,
                        describe = { h -> withContext(Dispatchers.IO) { host.describe(h) } },
                        percent = if (classifyQuery(q) == QueryKind.LATIN && percent in 0..99) percent else null,
                        selected = open.takeIf { wide }, onOpen = ::openEntry,
                    )
                }
            }
        }
    }

    if (wide) {
        Scaffold(topBar = { ScreenTopBar("Dictionary") }, contentWindowInsets = LocalContentInsets.current) { inner ->
            Row(Modifier.fillMaxSize().padding(inner)) {
                left(Modifier.width(400.dp).fillMaxHeight())
                VerticalDivider(Modifier.fillMaxHeight())
                Column(Modifier.weight(1f).fillMaxHeight()) {
                    val o = open
                    if (o == null) {
                        Box(Modifier.fillMaxSize().padding(screenMargin()), contentAlignment = Alignment.Center) {
                            Text("Select a word to see its entry", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    } else {
                        Row(Modifier.fillMaxWidth().padding(start = screenMargin(), end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                o.expression, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f).padding(vertical = 12.dp),
                            )
                            IconButton(onClick = { open = null }, modifier = Modifier.focusRing(CircleShape)) {
                                Icon(painterResource(R.drawable.ic_close), contentDescription = "Close entry")
                            }
                        }
                        EntryDetailBody(host, o, { open = null }, Modifier.weight(1f).fillMaxWidth())
                    }
                }
            }
        }
    } else {
        val o = open
        if (o != null) {
            BackHandler { open = null }
            Scaffold(topBar = { ScreenTopBar(o.expression, onBack = { open = null }) }, contentWindowInsets = LocalContentInsets.current) { inner ->
                EntryDetailBody(host, o, { open = null }, Modifier.fillMaxSize().padding(inner))
            }
        } else {
            Scaffold(contentWindowInsets = LocalContentInsets.current) { inner -> left(Modifier.fillMaxSize().padding(inner)) }
        }
    }
}

@Composable
private fun SearchField(query: String, onChange: (String) -> Unit, onSearch: () -> Unit, focus: FocusRequester, modifier: Modifier) {
    val container = MaterialTheme.colorScheme.surfaceContainerHigh
    TextField(
        value = query,
        onValueChange = onChange,
        modifier = modifier.focusRequester(focus).focusRing(CircleShape),
        placeholder = { Text("Search in Japanese, romaji or English", maxLines = 1, overflow = TextOverflow.Ellipsis) },
        leadingIcon = { Icon(painterResource(R.drawable.ic_search), contentDescription = null) },
        trailingIcon = {
            if (query.isNotEmpty()) {
                IconButton(onClick = { onChange(""); focus.requestFocus() }, modifier = Modifier.focusRing(CircleShape)) {
                    Icon(painterResource(R.drawable.ic_close), contentDescription = "Clear")
                }
            }
        },
        singleLine = true,
        shape = CircleShape,
        colors = TextFieldDefaults.colors(
            focusedContainerColor = container, unfocusedContainerColor = container, disabledContainerColor = container,
            focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
            disabledIndicatorColor = Color.Transparent, errorIndicatorColor = Color.Transparent,
        ),
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { onSearch() }),
    )
}

@Composable
private fun NoDictionary(onAdd: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(screenMargin()),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("Add a dictionary in Settings › Dictionaries", style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
        Button(onClick = onAdd, modifier = Modifier.padding(top = 16.dp).focusRing(CircleShape)) { Text("Open Dictionaries") }
    }
}

@Composable
private fun HistoryPane(
    history: List<String>,
    state: androidx.compose.foundation.lazy.LazyListState,
    onPick: (String) -> Unit,
    onEdit: (String) -> Unit,
    onClear: () -> Unit,
) {
    if (history.isEmpty()) {
        Text(
            "Type a word in Japanese (猫, ねこ), romaji (neko) or English (cat).",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = screenMargin(), vertical = 24.dp),
        )
        return
    }
    val margin = screenMargin()
    LazyColumn(Modifier.fillMaxSize(), state = state) {
        item(key = "header") {
            Row(Modifier.fillMaxWidth().padding(start = margin, end = margin - 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Recent searches", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onClear, modifier = Modifier.focusRing(CircleShape)) { Text("Clear history") }
            }
        }
        items(history, key = { it }) { h ->
            val shape = MaterialTheme.shapes.medium
            ListItem(
                leadingContent = { Icon(painterResource(R.drawable.ic_history), contentDescription = null) },
                headlineContent = { Text(h, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                trailingContent = {
                    IconButton(onClick = { onEdit(h) }, modifier = Modifier.focusRing(CircleShape)) {
                        Icon(painterResource(R.drawable.ic_north_west), contentDescription = "Edit “$h” in the search field")
                    }
                },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                modifier = Modifier.clip(shape).focusRing(shape).clickable(role = Role.Button) { onPick(h) },
            )
        }
    }
}

@Composable
private fun ResultsPane(
    hits: List<SearchHit>?,
    hitsFor: String,
    query: String,
    shown: Int,
    state: androidx.compose.foundation.lazy.LazyListState,
    summaries: MutableMap<String, HitSummary>,
    describe: suspend (SearchHit) -> HitSummary,
    percent: Int?,
    selected: OpenEntry?,
    onOpen: (SearchHit) -> Unit,
) {
    val margin = screenMargin()
    val settled = hits != null && hitsFor == query
    if (settled && hits.isNullOrEmpty()) {
        Column(Modifier.fillMaxSize()) {
            if (percent != null) IndexBanner(percent)
            Text(
                "No results for “$query”", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = margin, vertical = 24.dp),
            )
        }
        return
    }
    val list = hits.orEmpty()
    LazyColumn(Modifier.fillMaxSize(), state = state) {
        if (percent != null) item(key = "banner") { IndexBanner(percent) }
        items(list.take(shown), key = { it.key() }) { hit ->
            val k = hit.key()
            LaunchedEffect(k) {
                if (k !in summaries) summaries[k] = describe(hit)
            }
            ResultRow(hit, summaries[k], selected?.let { it.expression == hit.expression && it.reading == hit.reading } == true) { onOpen(hit) }
        }
        if (!settled && list.isEmpty()) item(key = "loading") {
            Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        }
    }
}

@Composable
private fun IndexBanner(percent: Int) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow, shape = MaterialTheme.shapes.medium,
        modifier = Modifier.padding(horizontal = screenMargin(), vertical = 8.dp).fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp)) {
            Text("Preparing English search… $percent%", style = MaterialTheme.typography.bodyMedium)
            Text(
                "Japanese and romaji results work meanwhile.", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 2.dp),
            )
            LinearProgressIndicator(progress = { percent / 100f }, modifier = Modifier.fillMaxWidth().padding(top = 12.dp))
        }
    }
}

@Composable
private fun ResultRow(hit: SearchHit, summary: HitSummary?, selected: Boolean, onClick: () -> Unit) {
    val shape = MaterialTheme.shapes.medium
    val scheme = MaterialTheme.colorScheme
    ListItem(
        overlineContent = if (hit.reading != hit.expression) ({ Text(hit.reading) }) else null,
        headlineContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(hit.expression, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                if (hit.common) {
                    Surface(
                        color = scheme.tertiaryContainer, contentColor = scheme.onTertiaryContainer, shape = MaterialTheme.shapes.small,
                        modifier = Modifier.padding(start = 8.dp),
                    ) {
                        Text("Common", style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
                    }
                }
            }
        },
        supportingContent = {
            Column {
                if (summary != null && summary.partsOfSpeech.isNotEmpty()) {
                    Text(
                        summary.partsOfSpeech.joinToString(" · "), style = MaterialTheme.typography.labelSmall,
                        color = scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(summary?.glosses ?: " ", style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (hit.alsoWritten.isNotEmpty()) {
                    Text(
                        "Also written " + hit.alsoWritten.joinToString(", "), style = MaterialTheme.typography.labelSmall,
                        color = scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        },
        colors = ListItemDefaults.colors(containerColor = if (selected) scheme.secondaryContainer else Color.Transparent),
        modifier = Modifier.clip(shape).focusRing(shape).clickable(role = Role.Button, onClick = onClick),
    )
}

/** The full entry: the same popup view as the overlay and the reader, sized to the page, with the Anki Add button. */
@Composable
private fun EntryDetailBody(host: DictionaryHost, open: OpenEntry, onClose: () -> Unit, modifier: Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val results by produceState<List<LookupResult>?>(null, open) {
        value = null
        value = withContext(Dispatchers.IO) { host.entryResults(open.expression, open.reading) }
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
                                val ok = withContext(Dispatchers.IO) { host.ankiAdd(r) }
                                if (p.current() === r) p.setAddState(if (ok) AddState.ADDED else AddState.UNAVAILABLE, if (ok) null else "Add failed")
                            }
                        },
                        widthOverridePx = widthPx, maxHeightFraction = 1f,
                    )
                    p.onClose = onClose
                    p
                }
                LaunchedEffect(popup) {
                    suspend fun check(r: LookupResult) {
                        val (s, label) = withContext(Dispatchers.IO) { host.ankiState(r) }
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

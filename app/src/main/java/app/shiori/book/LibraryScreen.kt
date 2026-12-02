package app.shiori.book

import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.shiori.R
import app.shiori.ui.LocalContentInsets
import app.shiori.ui.ScreenTopBar
import app.shiori.ui.focusRing
import app.shiori.ui.screenMargin
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/**
 * The Library destination: Continue reading card and the shelf as one scrolling grid, "Add book" FAB. Opening a book
 * starts the reader. A long press (or the "Delete" accessibility action) opens a menu; deleting hides the book at once
 * and offers Undo, and the files go only once the snackbar is gone (or the screen leaves composition).
 * [reloadKey] re-reads the shelf (bumped on resume, so progress updates).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun LibraryScreen(
    library: () -> Library,
    reloadKey: Any? = null,
    onOpen: (BookRecord) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var books by remember { mutableStateOf<List<BookRecord>?>(null) }
    var busy by remember { mutableStateOf(false) }
    /** Ids deleted from the list but whose files are still there (Undo possible). */
    val pending = remember { mutableStateListOf<String>() }

    suspend fun reload() { books = withContext(Dispatchers.IO) { library().books() } }
    LaunchedEffect(reloadKey) { reload() }

    // Leaving the screen commits what is pending: nothing is lost or leaked.
    DisposableEffect(Unit) {
        onDispose {
            val ids = pending.toList()
            if (ids.isNotEmpty()) {
                val lib = library()
                Thread { ids.forEach { lib.delete(it) } }.start()
            }
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            busy = true
            val message = withContext(Dispatchers.IO) {
                try {
                    val input = context.contentResolver.openInputStream(uri) ?: return@withContext "Couldn't open that file"
                    "Added “${library().import(input).title}”"
                } catch (e: EpubException) {
                    "Not a readable EPUB (${e.message})"
                } catch (e: Exception) {
                    "Import failed: ${e.message}"
                }
            }
            reload()
            busy = false
            snackbar.currentSnackbarData?.dismiss()
            snackbar.showSnackbar(message)
        }
    }

    fun delete(b: BookRecord) {
        pending += b.id
        scope.launch {
            snackbar.currentSnackbarData?.dismiss() // commits an earlier pending delete first
            val result = try {
                snackbar.showSnackbar("Deleted “${b.title}”", actionLabel = "Undo", withDismissAction = false)
            } catch (e: CancellationException) {
                throw e // the dispose handler commits it
            }
            if (result == SnackbarResult.ActionPerformed) {
                pending -= b.id
            } else {
                withContext(Dispatchers.IO) { library().delete(b.id) }
                reload()
                pending -= b.id
            }
        }
    }

    val shelf = books?.filter { it.id !in pending }
    val margin = screenMargin()

    Scaffold(
        topBar = { ScreenTopBar("Library") },
        snackbarHost = { SnackbarHost(snackbar) },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { if (!busy) picker.launch(arrayOf("application/epub+zip", "application/octet-stream")) },
                modifier = Modifier.focusRing(MaterialTheme.shapes.large),
                icon = {
                    if (busy) CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                    else Icon(painterResource(R.drawable.ic_add), contentDescription = null)
                },
                text = { Text(if (busy) "Adding…" else "Add book") },
            )
        },
        contentWindowInsets = LocalContentInsets.current,
    ) { inner ->
        when {
            shelf == null -> Unit
            shelf.isEmpty() -> Column(
                Modifier.fillMaxSize().padding(inner).padding(horizontal = margin),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text("No books yet", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Add an EPUB to read it with tap-to-look-up, sentence translation and Anki. Vertical text and furigana are supported.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(top = 8.dp).widthIn(max = 400.dp),
                )
            }
            else -> {
                val dir = LocalLayoutDirection.current
                val continueBook = shelf.filter { it.openedAt > 0 }.maxByOrNull { it.openedAt }
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(112.dp),
                    contentPadding = PaddingValues(
                        start = margin + inner.calculateLeftPadding(dir), end = margin + inner.calculateRightPadding(dir),
                        top = 8.dp + inner.calculateTopPadding(), bottom = 96.dp + inner.calculateBottomPadding(),
                    ),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    if (continueBook != null) {
                        item(key = "continue", span = { GridItemSpan(maxLineSpan) }) {
                            ContinueCard(continueBook, library) { onOpen(continueBook) }
                        }
                    }
                    items(shelf, key = { it.id }) { b ->
                        ShelfBook(b, library, onOpen = { onOpen(b) }, onDelete = { delete(b) })
                    }
                }
            }
        }
    }
}

/** Cover bitmap for [b], decoded off the main thread; null while loading or when the book has none. */
@Composable
private fun rememberCover(b: BookRecord, library: () -> Library): ImageBitmap? {
    val cover by produceState<ImageBitmap?>(null, b.id, b.hasCover) {
        value = if (!b.hasCover) null else withContext(Dispatchers.IO) {
            try {
                val f = library().cover(b.id)
                val opts = BitmapFactory.Options().apply { inSampleSize = 2 }
                BitmapFactory.decodeFile(f.path, opts)?.asImageBitmap()
            } catch (e: Exception) { null }
        }
    }
    return cover
}

@Composable
private fun Cover(b: BookRecord, library: () -> Library, modifier: Modifier = Modifier) {
    val cover = rememberCover(b, library)
    Surface(
        modifier.aspectRatio(2f / 3f),
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
    ) {
        if (cover != null) {
            Image(cover, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        } else {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    b.title, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center,
                    maxLines = 5, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(8.dp),
                )
            }
        }
    }
}

@Composable
private fun ContinueCard(b: BookRecord, library: () -> Library, onOpen: () -> Unit) {
    Box(Modifier.fillMaxWidth()) {
        Card(
            onClick = onOpen,
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
            modifier = Modifier.widthIn(max = 640.dp).fillMaxWidth().focusRing(MaterialTheme.shapes.medium),
        ) {
            Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Cover(b, library, Modifier.width(56.dp))
                Column(Modifier.weight(1f).padding(start = 16.dp)) {
                    Text("Continue reading", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(b.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        LinearProgressIndicator(
                            progress = { b.position.fraction.toFloat() },
                            modifier = Modifier.weight(1f),
                            drawStopIndicator = {},
                        )
                        Text(
                            "${(b.position.fraction * 100).roundToInt()}%",
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(start = 12.dp),
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ShelfBook(b: BookRecord, library: () -> Library, onOpen: () -> Unit, onDelete: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    val shape = MaterialTheme.shapes.small
    val started = b.position.fraction > 0
    val meta = listOfNotNull(b.author, if (started) "${(b.position.fraction * 100).roundToInt()}%" else null)
    Box {
        Column(
            Modifier
                .clip(shape)
                .focusRing(shape)
                .combinedClickable(onClick = onOpen, onLongClick = { menu = true }, onLongClickLabel = "Show menu")
                .semantics(mergeDescendants = true) {
                    customActions = listOf(CustomAccessibilityAction("Delete") { onDelete(); true })
                },
        ) {
            Cover(b, library, Modifier.fillMaxWidth())
            if (started) {
                LinearProgressIndicator(
                    progress = { b.position.fraction.toFloat() },
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp).height(4.dp),
                    drawStopIndicator = {},
                )
            }
            Text(
                b.title, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 8.dp),
            )
            if (meta.isNotEmpty()) {
                Text(
                    meta.joinToString(" · "), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            DropdownMenuItem(
                text = { Text("Delete") },
                leadingIcon = { Icon(painterResource(R.drawable.ic_delete), contentDescription = null) },
                onClick = { menu = false; onDelete() },
                modifier = Modifier.focusRing(MaterialTheme.shapes.extraSmall),
            )
        }
    }
}

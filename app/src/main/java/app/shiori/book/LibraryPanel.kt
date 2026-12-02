package app.shiori.book

import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.shiori.ui.SumiButton
import app.shiori.ui.SumiC
import app.shiori.ui.SumiStyle
import app.shiori.ui.sumiClickable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/**
 * The book shelf: cover grid, Import, and delete (tap ✕, then "Delete?" within 3 s, as for dictionaries).
 * Opening a book starts [ReaderActivity]. [reloadKey] re-reads the shelf (bumped on resume, so progress updates).
 */
@Composable
fun LibraryPanel(
    library: () -> Library,
    modifier: Modifier = Modifier,
    reloadKey: Any? = null,
    onOpen: (BookRecord) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var books by remember { mutableStateOf<List<BookRecord>?>(null) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var confirming by remember { mutableStateOf<String?>(null) }

    suspend fun reload() { books = withContext(Dispatchers.IO) { library().books() } }
    LaunchedEffect(reloadKey) { reload() }
    LaunchedEffect(confirming) { if (confirming != null) { delay(3000); confirming = null } }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            busy = true
            message = withContext(Dispatchers.IO) {
                try {
                    val input = context.contentResolver.openInputStream(uri) ?: return@withContext "Couldn't open that file"
                    "Added ${library().import(input).title}"
                } catch (e: EpubException) {
                    "Not a readable EPUB (${e.message})"
                } catch (e: Exception) {
                    "Import failed: ${e.message}"
                }
            }
            reload()
            busy = false
        }
    }

    Column(modifier.background(SumiC.panel, MaterialTheme.shapes.medium).padding(start = 14.dp, end = 14.dp, top = 10.dp, bottom = 14.dp)) {
        Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Books", style = SumiC.style(17.sp, weight = FontWeight.SemiBold), modifier = Modifier.weight(1f))
            SumiButton(if (busy) "Importing…" else "Import", style = SumiStyle.FILLED, enabled = !busy, padding = 16.dp) {
                picker.launch(arrayOf("application/epub+zip", "application/octet-stream"))
            }
        }
        message?.let { Text(it, style = SumiC.style(12.sp, SumiC.meta), modifier = Modifier.padding(bottom = 6.dp)) }
        val list = books
        when {
            list == null -> Unit
            list.isEmpty() -> Text(
                "Import an EPUB to read it with tap-to-look-up, sentence translation and Anki. Vertical text and furigana are supported.",
                style = SumiC.style(13.sp, SumiC.secondary),
                modifier = Modifier.padding(vertical = 8.dp),
            )
            else -> LazyVerticalGrid(
                columns = GridCells.Adaptive(132.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                items(list, key = { it.id }) { b ->
                    BookCard(
                        b, library, armed = confirming == b.id,
                        onOpen = { onOpen(b) },
                        onDelete = {
                            if (confirming == b.id) {
                                confirming = null
                                scope.launch { withContext(Dispatchers.IO) { library().delete(b.id) }; reload() }
                            } else confirming = b.id
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun BookCard(b: BookRecord, library: () -> Library, armed: Boolean, onOpen: () -> Unit, onDelete: () -> Unit) {
    val cover by produceState<ImageBitmap?>(null, b.id, b.hasCover) {
        value = if (!b.hasCover) null else withContext(Dispatchers.IO) {
            try {
                val f = library().cover(b.id)
                val opts = BitmapFactory.Options().apply { inSampleSize = 2 }
                BitmapFactory.decodeFile(f.path, opts)?.asImageBitmap()
            } catch (e: Exception) { null }
        }
    }
    val shape = MaterialTheme.shapes.small
    Column {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(2f / 3f)
                .sumiClickable(shape, fill = SumiC.row, onClick = onOpen)
                .clip(shape)
                .semantics { contentDescription = "Open ${b.title}" },
            contentAlignment = Alignment.Center,
        ) {
            val c = cover
            if (c != null) {
                Image(c, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            } else {
                Text(
                    b.title, style = SumiC.style(15.sp, SumiC.text, FontWeight.Medium), textAlign = TextAlign.Center,
                    maxLines = 5, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(12.dp),
                )
            }
        }
        LinearProgressIndicator(
            progress = { b.position.fraction.toFloat() },
            modifier = Modifier.fillMaxWidth().padding(top = 6.dp).height(3.dp),
            color = SumiC.accent,
            trackColor = SumiC.control,
            drawStopIndicator = {},
        )
        Row(verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f).padding(top = 4.dp)) {
                Text(b.title, style = SumiC.style(13.sp), maxLines = 2, overflow = TextOverflow.Ellipsis)
                val meta = listOfNotNull(b.author, if (b.position.fraction > 0) "${(b.position.fraction * 100).roundToInt()}%" else null)
                if (meta.isNotEmpty()) Text(meta.joinToString(" · "), style = SumiC.style(11.sp, SumiC.meta), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (armed) {
                SumiButton("Delete?", style = SumiStyle.OUTLINED, danger = true, visible = 32.dp, fontSize = 12.sp, padding = 8.dp, onClick = onDelete)
            } else {
                SumiButton(
                    "✕", modifier = Modifier.semantics { contentDescription = "Delete ${b.title}" },
                    style = SumiStyle.TEXT, visible = 32.dp, fontSize = 12.sp, padding = 0.dp, color = SumiC.secondary, onClick = onDelete,
                )
            }
        }
    }
}

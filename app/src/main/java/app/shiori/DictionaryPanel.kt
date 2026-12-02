package app.shiori

import android.net.Uri
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.shiori.dict.DictInfo
import app.shiori.dict.DictionaryDb
import app.shiori.dict.importYomitanZip
import app.shiori.ui.SumiButton
import app.shiori.ui.SumiC
import app.shiori.ui.SumiStyle
import app.shiori.ui.SumiSwitch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Dictionary manager: enable, order, delete and Import. Database work runs on IO, then the list is reloaded and
 * [onChanged] fires. [scrollable] gives the list its own scroll (wide layout); otherwise it lays out in full inside
 * the page's scroll.
 */
@Composable
fun DictionaryPanel(
    db: () -> DictionaryDb,
    modifier: Modifier = Modifier,
    scrollable: Boolean = true,
    reloadKey: Any? = null,
    onChanged: () -> Unit = {},
    initial: List<DictInfo>? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var infos by remember { mutableStateOf(initial ?: emptyList()) }
    var busy by remember { mutableStateOf(false) }
    var confirming by remember { mutableStateOf<String?>(null) }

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
    }
    // First tap on delete arms it as "Delete?" for 3 s; a second tap in that time deletes.
    LaunchedEffect(confirming) {
        if (confirming != null) { delay(3000); confirming = null }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) run { context.contentResolver.openInputStream(uri)?.use { importYomitanZip(it, db()) } }
    }

    Column(
        modifier
            .background(SumiC.panel, RoundedCornerShape(14.dp))
            .padding(start = 14.dp, end = 14.dp, top = 10.dp, bottom = 14.dp),
    ) {
        Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Dictionaries", style = SumiC.style(17.sp, weight = FontWeight.SemiBold), modifier = Modifier.weight(1f))
            SumiButton("Import", style = SumiStyle.FILLED, enabled = !busy, padding = 16.dp) {
                picker.launch(arrayOf("application/zip"))
            }
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 4.dp), color = SumiC.accent, trackColor = SumiC.control)

        val row: @Composable (Int, DictInfo) -> Unit = { i, d ->
            DictionaryRow(
                d, i, infos.size, busy, armed = confirming == d.title,
                onToggle = { on -> run { db().setEnabled(d.title, on) } },
                onMove = { delta -> run { db().move(d.title, delta) } },
                onDelete = {
                    if (confirming == d.title) { confirming = null; run { db().delete(d.title) } } else confirming = d.title
                },
            )
        }
        if (infos.isEmpty() && !busy) {
            Text(
                "Import Yomitan dictionaries: a term dictionary such as Jitendex or JMdict, and optionally a frequency list such as JPDB.",
                style = SumiC.style(13.sp, SumiC.secondary),
                modifier = Modifier.padding(vertical = 8.dp),
            )
        }
        if (scrollable) {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                itemsIndexed(infos, key = { _, d -> d.title }) { i, d -> row(i, d) }
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) { infos.forEachIndexed { i, d -> row(i, d) } }
        }
    }
}

@Composable
private fun DictionaryRow(
    d: DictInfo,
    index: Int,
    count: Int,
    busy: Boolean,
    armed: Boolean,
    onToggle: (Boolean) -> Unit,
    onMove: (Int) -> Unit,
    onDelete: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .background(SumiC.row, RoundedCornerShape(12.dp))
            .padding(start = 6.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SumiSwitch(d.enabled, onToggle, Modifier.semantics { contentDescription = "Use ${d.title}" })
        Column(Modifier.weight(1f).padding(start = 2.dp)) {
            Text(
                d.title,
                style = SumiC.style(14.sp, if (d.enabled) SumiC.text else SumiC.secondary),
                maxLines = 1,
                overflow = TextOverflow.MiddleEllipsis,
            )
            val meta = dictMeta(d.revision)
            if (meta.isNotEmpty()) {
                Text(meta, style = SumiC.style(10.5.sp, if (d.enabled) SumiC.meta else DISABLED_META), maxLines = 1)
            }
        }
        IconText("▲", "Move up", index > 0 && !busy) { onMove(-1) }
        IconText("▼", "Move down", index < count - 1 && !busy) { onMove(1) }
        Spacer(Modifier.width(2.dp))
        if (armed) {
            SumiButton("Delete?", style = SumiStyle.ACCENT_OUTLINE, visible = 32.dp, fontSize = 13.sp, padding = 6.dp, onClick = onDelete)
        } else {
            IconText("✕", "Delete", !busy, size = 13, color = SumiC.secondary, onClick = onDelete)
        }
    }
}

@Composable
private fun IconText(glyph: String, desc: String, enabled: Boolean, size: Int = 11, color: Color = SumiC.faint, onClick: () -> Unit) {
    SumiButton(
        glyph,
        modifier = Modifier.width(40.dp).semantics { contentDescription = desc },
        style = SumiStyle.GHOST,
        enabled = enabled,
        visible = 32.dp,
        fontSize = size.sp,
        color = color,
        padding = 0.dp,
        onClick = onClick,
    )
}

private val DISABLED_META = Color(0xFF7A8292)

/** Short second line for a dictionary row: "Terms, 2025.02.11.0" becomes "Terms 2025-02-11"; never cut mid-word. */
internal fun dictMeta(revision: String?): String {
    if (revision.isNullOrBlank()) return ""
    var s = revision.trim().replace(",", "")
    s = Regex("""(\d{4})[.-](\d{2})[.-](\d{2})(?:\.\d+)*""").replace(s) { "${it.groupValues[1]}-${it.groupValues[2]}-${it.groupValues[3]}" }
    while (s.length > 24 && s.contains(' ')) s = s.substringBeforeLast(' ')
    return s
}

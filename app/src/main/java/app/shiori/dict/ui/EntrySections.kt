package app.shiori.dict.ui

import android.content.Context
import android.provider.Settings
import android.util.Log
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.PathParser
import app.shiori.LOG_TAG
import app.shiori.R
import app.shiori.dict.ConjugationRow
import app.shiori.dict.KanjiCard
import app.shiori.dict.KanjiStrokes
import app.shiori.dict.RECOMMENDED_DICTIONARIES
import app.shiori.dict.KANJIVG_TITLE
import app.shiori.ui.focusRing
import kotlin.math.ceil
import kotlinx.coroutines.launch

@Composable
private fun SectionCard(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        content = content,
    )
}

/** Plain and polite forms in a table, collapsed until the header is tapped. */
@Composable
internal fun ConjugationSection(word: String, rows: List<ConjugationRow>, modifier: Modifier = Modifier) {
    var expanded by rememberSaveable(word) { mutableStateOf(false) }
    SectionCard(modifier) {
        Column {
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .focusRing(MaterialTheme.shapes.medium)
                    .semantics { stateDescription = if (expanded) "Expanded" else "Collapsed" }
                    .clickable(onClickLabel = if (expanded) "Hide conjugations" else "Show conjugations", role = Role.Button) { expanded = !expanded }
                    .padding(start = 16.dp, end = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Conjugations", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                Icon(
                    painterResource(R.drawable.ic_chevron_right), contentDescription = null,
                    modifier = Modifier.size(24.dp).rotate(if (expanded) 90f else 0f),
                )
            }
            AnimatedVisibility(expanded) {
                Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp)) {
                    Row(Modifier.fillMaxWidth().padding(bottom = 4.dp)) {
                        for ((text, weight) in listOf("Form" to 0.8f, "Plain" to 1f, "Polite" to 1.1f)) {
                            Text(text, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(weight))
                        }
                    }
                    for (row in rows) {
                        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                            Text(row.label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(0.8f))
                            Text(row.plain ?: "—", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                            Text(row.polite ?: "—", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1.1f))
                        }
                    }
                }
            }
        }
    }
}

/** One card per kanji of the headword, and a hint for each dictionary that is not installed. */
@Composable
internal fun KanjiCards(
    cards: List<KanjiCard>,
    hasStrokeData: Boolean,
    hasKanjiData: Boolean,
    onGetDictionaries: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Kanji", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(start = 4.dp, top = 4.dp))
        if (!hasStrokeData) {
            val size = RECOMMENDED_DICTIONARIES.firstOrNull { it.identity == KANJIVG_TITLE }?.sizeMb
            DownloadHint("Stroke order diagrams are a free download${size?.let { " ($it MB)" } ?: ""}.", onGetDictionaries)
        }
        if (!hasKanjiData) DownloadHint("Kanji meanings and readings come from KANJIDIC, a free download.", onGetDictionaries)
        for (card in cards) KanjiCardView(card)
        Text(
            "Stroke order: KanjiVG, CC BY-SA 3.0",
            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 4.dp),
        )
    }
}

@Composable
private fun DownloadHint(text: String, onGet: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f).padding(start = 4.dp))
        TextButton(onClick = onGet, modifier = Modifier.heightIn(min = 48.dp)) { Text("Get it") }
    }
}

@Composable
private fun KanjiCardView(card: KanjiCard) {
    SectionCard {
        Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            val strokes = card.strokes
            if (strokes != null) {
                StrokeDiagram(card.character, strokes, Modifier.size(DIAGRAM_SIZE))
            } else {
                Box(Modifier.size(DIAGRAM_SIZE), contentAlignment = Alignment.Center) {
                    Text(card.character, fontSize = 88.sp, color = MaterialTheme.colorScheme.onSurface)
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                val info = card.info
                if (info == null) {
                    Text("No kanji data for ${card.character}.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    if (info.meanings.isNotEmpty()) Text(info.meanings.joinToString(", "), style = MaterialTheme.typography.bodyLarge)
                    Readings("On", info.onyomi)
                    Readings("Kun", info.kunyomi)
                    if (info.summary.isNotEmpty()) {
                        Text(info.summary, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

@Composable
private fun Readings(label: String, readings: List<String>) {
    if (readings.isEmpty()) return
    Text(
        buildAnnotatedString {
            withStyle(SpanStyle(color = MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.Medium)) { append("$label  ") }
            append(readings.joinToString("、"))
        },
        style = MaterialTheme.typography.bodyMedium,
    )
}

private val DIAGRAM_SIZE = 120.dp

/** Milliseconds a stroke takes to draw at normal animation speed. */
private const val STROKE_MS = 350

/** The system's animation speed (0 when the user turned animations off). */
private fun animatorScale(context: Context): Float =
    Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)

private class StrokePath(val path: Path, val length: Float)

/** Strokes in onSurface with their numbers in onSurfaceVariant. Tapping replays the drawing stroke by stroke. */
@Composable
private fun StrokeDiagram(character: String, strokes: KanjiStrokes, modifier: Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val parsed = remember(strokes) {
        val measure = PathMeasure()
        strokes.paths.mapNotNull { d ->
            try {
                val path = PathParser.createPathFromPathData(d).asComposePath()
                measure.setPath(path, false)
                StrokePath(path, measure.length)
            } catch (e: RuntimeException) {
                Log.w(LOG_TAG, "bad stroke path for $character", e)
                null
            }
        }
    }
    // Progress counts strokes: 2.5 is two strokes drawn and half of the third.
    val progress = remember(parsed) { Animatable(parsed.size.toFloat()) }
    val ink = MaterialTheme.colorScheme.onSurface
    val ghost = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f)
    val numberColor = MaterialTheme.colorScheme.onSurfaceVariant
    val paint = remember(numberColor) {
        android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = numberColor.toArgb(); textAlign = android.graphics.Paint.Align.LEFT }
    }
    val segment = remember { Path() }
    val measure = remember { PathMeasure() }
    Canvas(
        modifier
            .clickable(onClickLabel = "Replay stroke order", role = Role.Button) {
                scope.launch {
                    val scale = animatorScale(context)
                    val n = parsed.size.toFloat()
                    progress.snapTo(0f)
                    if (scale <= 0f) progress.snapTo(n) else progress.animateTo(n, tween((n * STROKE_MS * scale).toInt(), easing = LinearEasing))
                }
            }
            .semantics { contentDescription = "Stroke order of $character, ${parsed.size} strokes" }
    ) {
        val scale = size.minDimension / KanjiStrokes.CANVAS
        val style = Stroke(width = 3f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        withTransform({ scale(scale, scale, pivot = Offset.Zero) }) {
            parsed.forEachIndexed { i, stroke ->
                val done = (progress.value - i).coerceIn(0f, 1f)
                if (done < 1f) drawPath(stroke.path, ghost, style = style)
                when {
                    done >= 1f -> drawPath(stroke.path, ink, style = style)
                    done > 0f -> {
                        segment.reset()
                        measure.setPath(stroke.path, false)
                        measure.getSegment(0f, stroke.length * done, segment, true)
                        drawPath(segment, ink, style = style)
                    }
                }
            }
        }
        paint.textSize = 8f * scale
        val shown = ceil(progress.value).toInt()
        strokes.numbers.take(shown).forEachIndexed { i, n ->
            drawContext.canvas.nativeCanvas.drawText((i + 1).toString(), n.x * scale, n.y * scale, paint)
        }
    }
}

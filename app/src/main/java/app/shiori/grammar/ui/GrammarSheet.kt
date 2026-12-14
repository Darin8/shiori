package app.shiori.grammar.ui

import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.heightIn
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.unit.dp
import app.shiori.R
import app.shiori.grammar.GrammarPoint
import app.shiori.grammar.GrammarResult
import app.shiori.grammar.locatePoints
import app.shiori.ui.focusRing
import kotlinx.coroutines.launch

/** A point's colour: its words in the sentence and its number share it, so the two read as one. */
private class PointTint(val container: Color, val content: Color)

/**
 * The grammar breakdown of a line from the Backlog or the reader: the sentence with each point's words tinted stays at the top, and the
 * translation and a card per point scroll under it. Tapping a card or its words in the sentence selects that point in
 * both, so the words and their explanation are on screen together. [before] is the text before the line, sent as
 * context; [explain] asks the explainer ([fresh] for a new answer) and [openSettings] opens the translation settings.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GrammarSheet(
    sentence: String,
    before: String?,
    explain: suspend (sentence: String, before: String?, fresh: Boolean) -> GrammarResult,
    openSettings: () -> Unit,
    onDismiss: () -> Unit,
) {
    var request by remember { mutableIntStateOf(0) }
    var fresh by remember { mutableStateOf(false) }
    val result by produceState<GrammarResult?>(null, sentence, request) {
        value = null
        value = explain(sentence, before, fresh)
    }
    var selected by rememberSaveable(sentence) { mutableIntStateOf(-1) }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        val listState = rememberLazyListState()
        val scope = rememberCoroutineScope()
        val explained = result as? GrammarResult.Explained
        val points = explained?.breakdown?.points.orEmpty()
        val ranges = remember(explained) { locatePoints(sentence, points) }
        val scheme = MaterialTheme.colorScheme
        val tints = remember(scheme) {
            // Secondary container sits too close to the sheet's surfaces in dark themes to mark words.
            listOf(PointTint(scheme.primaryContainer, scheme.onPrimaryContainer), PointTint(scheme.tertiaryContainer, scheme.onTertiaryContainer))
        }
        val chosen = PointTint(scheme.primary, scheme.onPrimary)
        val translation = explained?.breakdown?.translation.orEmpty()
        // Items above the first point card: the translation when there is one, and the heading.
        val firstPoint = if (translation.isBlank()) 1 else 2
        fun tintOf(i: Int) = if (i == selected) chosen else tints[i % tints.size]
        fun select(i: Int) {
            selected = if (selected == i) -1 else i
            if (selected >= 0) scope.launch { listState.animateScrollToItem(firstPoint + selected) }
        }

        Column(Modifier.padding(horizontal = 24.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(painterResource(R.drawable.ic_auto_awesome), contentDescription = null, tint = scheme.primary, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text("Grammar", style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
            }
            SentenceCard(sentence, ranges, selected, ::tintOf, onSelect = ::select, modifier = Modifier.padding(top = 12.dp))
            LazyColumn(
                state = listState,
                modifier = Modifier.weight(1f, fill = false),
                contentPadding = PaddingValues(top = 16.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
            when (val r = result) {
                null -> {
                    item(key = "loading") { Loading() }
                    items(3) { PlaceholderCard() }
                }
                GrammarResult.NoServer -> item(key = "noServer") { NoServer(openSettings) }
                is GrammarResult.Failed -> item(key = "failed") {
                    Failed(r.message) { fresh = false; request++ }
                }
                is GrammarResult.Explained -> {
                    if (translation.isNotBlank()) item(key = "translation") { Translation(translation) }
                    item(key = "heading") {
                        Text(
                            when (points.size) { 0 -> "No grammar points found"; 1 -> "1 grammar point"; else -> "${points.size} grammar points" },
                            style = MaterialTheme.typography.labelLarge, color = scheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 4.dp).semantics { heading() },
                        )
                    }
                    itemsIndexed(points, key = { i, _ -> "point$i" }) { i, p ->
                        PointCard(i + 1, p, tintOf(i), selected = i == selected, onClick = { select(i) })
                    }
                    item(key = "footer") {
                        Footer(r.model) { fresh = true; selected = -1; request++ }
                    }
                }
            }
            }
        }
    }
}

@Composable
private fun SentenceCard(
    sentence: String,
    ranges: List<IntRange?>,
    selected: Int,
    tintOf: (Int) -> PointTint,
    onSelect: (Int) -> Unit,
    modifier: Modifier,
) {
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    val faded = selected >= 0
    val text = buildAnnotatedString {
        append(sentence)
        ranges.forEachIndexed { i, range ->
            if (range == null) return@forEachIndexed
            val t = tintOf(i)
            val dim = faded && i != selected
            addStyle(SpanStyle(background = t.container.copy(alpha = if (dim) 0.35f else 1f), color = if (dim) Color.Unspecified else t.content), range.first, range.last + 1)
        }
    }
    // Pinned above the points, so a long line at a large font scrolls inside its card rather than crowding them out.
    val maxHeight = with(LocalDensity.current) { (LocalWindowInfo.current.containerSize.height * 0.4f).toDp() }
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHighest, shape = MaterialTheme.shapes.large, modifier = modifier) {
        Column(Modifier.fillMaxWidth().heightIn(max = maxHeight).verticalScroll(rememberScrollState()).padding(16.dp)) {
            Text(
                text,
                style = MaterialTheme.typography.headlineSmall,
                onTextLayout = { layout = it },
                modifier = Modifier.pointerInput(ranges) {
                    detectTapGestures { pos ->
                        val at = layout?.getOffsetForPosition(pos) ?: return@detectTapGestures
                        ranges.indexOfFirst { it != null && at in it }.takeIf { it >= 0 }?.let(onSelect)
                    }
                },
            )
        }
    }
}

@Composable
private fun Translation(text: String) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("Translation", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(text, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun PointCard(number: Int, point: GrammarPoint, tint: PointTint, selected: Boolean, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        shape = MaterialTheme.shapes.medium,
        color = scheme.surfaceContainerHigh,
        border = if (selected) BorderStroke(2.dp, scheme.primary) else null,
        modifier = Modifier.fillMaxWidth().focusRing(MaterialTheme.shapes.medium),
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(28.dp).background(tint.container, CircleShape), contentAlignment = Alignment.Center) {
                    Text("$number", style = MaterialTheme.typography.labelLarge, color = tint.content)
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(point.pattern, style = MaterialTheme.typography.titleMedium)
                    if (point.text.isNotBlank() && point.text != point.pattern) {
                        Text("「${point.text}」", style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
                    }
                }
                point.level?.let { level ->
                    Surface(shape = MaterialTheme.shapes.small, color = Color.Transparent, border = BorderStroke(1.dp, scheme.outline)) {
                        Text(level, style = MaterialTheme.typography.labelMedium, color = scheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp))
                    }
                }
            }
            if (point.meaning.isNotBlank()) {
                Text(point.meaning, style = MaterialTheme.typography.titleSmall, color = scheme.primary, modifier = Modifier.padding(top = 12.dp))
            }
            Text(
                point.explanation, style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(top = if (point.meaning.isNotBlank()) 4.dp else 12.dp),
            )
        }
    }
}

@Composable
private fun Loading() {
    Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
        Spacer(Modifier.width(12.dp))
        Text("Breaking down the grammar…", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Where a point card will be while the answer comes in. Decorative. */
@Composable
private fun PlaceholderCard() {
    val pulse by rememberInfiniteTransition(label = "placeholder").animateFloat(
        0.45f, 1f, infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "alpha",
    )
    val bar = MaterialTheme.colorScheme.surfaceContainerHighest
    Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp).alpha(pulse), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(28.dp).background(bar, CircleShape))
                Spacer(Modifier.width(12.dp))
                Box(Modifier.width(120.dp).height(18.dp).background(bar, MaterialTheme.shapes.extraSmall))
            }
            Box(Modifier.fillMaxWidth(0.6f).height(14.dp).background(bar, MaterialTheme.shapes.extraSmall))
            Box(Modifier.fillMaxWidth().height(14.dp).background(bar, MaterialTheme.shapes.extraSmall))
        }
    }
}

@Composable
private fun NoServer(openSettings: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Set up a chat server first", style = MaterialTheme.typography.titleMedium)
        Text(
            "Grammar breakdowns come from the chat server in Settings › Translation. Add your Gemini address, model and API key there.",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Button(onClick = openSettings, modifier = Modifier.padding(top = 4.dp).focusRing(CircleShape)) { Text("Open translation settings") }
    }
}

@Composable
private fun Failed(message: String, onRetry: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
        FilledTonalButton(onClick = onRetry, modifier = Modifier.focusRing(CircleShape)) { Text("Try again") }
    }
}

@Composable
private fun Footer(model: String, onAgain: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            "Explained by $model. It can make mistakes.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onAgain, modifier = Modifier.focusRing(CircleShape)) { Text("Explain again") }
    }
}

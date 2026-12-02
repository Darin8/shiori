package app.shiori.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.shiori.R

/**
 * Compose side of the Sumi design. Every colour is a [MaterialTheme] role built from [Sumi.DARK] / [Sumi.LIGHT], so
 * the setup screen and the Views-based overlay (popup, tap layer, region editor) stay identical and both follow the
 * phone's dark/light setting. [SumiC] keeps the old property names (as theme reads) until the screens move to stock
 * Material 3 components. Every control is D-pad focusable and shows the primary ring while focused, since Shiori is
 * driven from gamepads on handhelds.
 */
object SumiC {
    val ink: Color @Composable get() = MaterialTheme.colorScheme.surface
    val panel: Color @Composable get() = MaterialTheme.colorScheme.surfaceContainerLow
    val row: Color @Composable get() = MaterialTheme.colorScheme.surfaceContainerHigh
    val control: Color @Composable get() = MaterialTheme.colorScheme.surfaceContainerHighest
    val segment: Color @Composable get() = MaterialTheme.colorScheme.surfaceContainer
    val hair: Color @Composable get() = MaterialTheme.colorScheme.outlineVariant
    val outline: Color @Composable get() = MaterialTheme.colorScheme.outlineVariant
    val outlineStrong: Color @Composable get() = MaterialTheme.colorScheme.outline
    val text: Color @Composable get() = MaterialTheme.colorScheme.onSurface
    val secondary: Color @Composable get() = MaterialTheme.colorScheme.onSurfaceVariant
    val meta: Color @Composable get() = MaterialTheme.colorScheme.onSurfaceVariant
    val faint: Color @Composable get() = MaterialTheme.colorScheme.outline
    val accent: Color @Composable get() = MaterialTheme.colorScheme.primary
    val onAccent: Color @Composable get() = MaterialTheme.colorScheme.onPrimary
    val positive: Color @Composable get() = MaterialTheme.colorScheme.tertiary
    val error: Color @Composable get() = MaterialTheme.colorScheme.error

    val plex = FontFamily(
        Font(R.font.ibm_plex_sans_jp_regular, FontWeight.Normal),
        Font(R.font.ibm_plex_sans_jp_medium, FontWeight.Medium),
        Font(R.font.ibm_plex_sans_jp_semibold, FontWeight.SemiBold),
    )

    @Composable
    fun style(size: TextUnit, color: Color = text, weight: FontWeight = FontWeight.Normal) =
        TextStyle(fontFamily = plex, fontSize = size, color = color, fontWeight = weight)
}

private fun Int.c() = Color(this)

private fun SumiPalette.scheme(dark: Boolean): ColorScheme =
    (if (dark) darkColorScheme() else lightColorScheme()).copy(
        primary = primary.c(), onPrimary = onPrimary.c(), primaryContainer = primaryContainer.c(),
        onPrimaryContainer = onPrimaryContainer.c(), inversePrimary = inversePrimary.c(),
        secondary = secondary.c(), onSecondary = onSecondary.c(), secondaryContainer = secondaryContainer.c(),
        onSecondaryContainer = onSecondaryContainer.c(),
        tertiary = tertiary.c(), onTertiary = onTertiary.c(), tertiaryContainer = tertiaryContainer.c(),
        onTertiaryContainer = onTertiaryContainer.c(),
        background = surface.c(), onBackground = onSurface.c(),
        surface = surface.c(), onSurface = onSurface.c(), surfaceVariant = surfaceVariant.c(),
        onSurfaceVariant = onSurfaceVariant.c(), surfaceTint = primary.c(),
        inverseSurface = inverseSurface.c(), inverseOnSurface = inverseOnSurface.c(),
        error = error.c(), onError = onError.c(), errorContainer = errorContainer.c(), onErrorContainer = onErrorContainer.c(),
        outline = outline.c(), outlineVariant = outlineVariant.c(), scrim = scrim.c(),
        surfaceBright = surfaceBright.c(), surfaceDim = surfaceDim.c(),
        surfaceContainerLowest = surfaceContainerLowest.c(), surfaceContainerLow = surfaceContainerLow.c(),
        surfaceContainer = surfaceContainer.c(), surfaceContainerHigh = surfaceContainerHigh.c(),
        surfaceContainerHighest = surfaceContainerHighest.c(),
    )

private fun sumiTypography(): Typography {
    val f = SumiC.plex
    fun t(size: Int, line: Int, w: FontWeight = FontWeight.Normal) =
        TextStyle(fontFamily = f, fontSize = size.sp, lineHeight = line.sp, fontWeight = w)
    return Typography(
        displayLarge = t(57, 64), displayMedium = t(45, 52), displaySmall = t(36, 44),
        headlineLarge = t(32, 40), headlineMedium = t(28, 36), headlineSmall = t(24, 32),
        titleLarge = t(22, 28), titleMedium = t(16, 24, FontWeight.Medium), titleSmall = t(14, 20, FontWeight.Medium),
        bodyLarge = t(16, 24), bodyMedium = t(14, 20), bodySmall = t(12, 16),
        labelLarge = t(14, 20, FontWeight.Medium), labelMedium = t(12, 16, FontWeight.Medium), labelSmall = t(11, 16, FontWeight.Medium),
    )
}

@Composable
fun SumiTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = (if (dark) Sumi.DARK else Sumi.LIGHT).scheme(dark),
        typography = sumiTypography(),
        shapes = Shapes(
            extraSmall = RoundedCornerShape(4.dp), small = RoundedCornerShape(8.dp), medium = RoundedCornerShape(12.dp),
            large = RoundedCornerShape(16.dp), extraLarge = RoundedCornerShape(28.dp),
        ),
        content = content,
    )
}

/**
 * A clickable surface: [fill] and an optional [stroke], a light ripple, and a 2dp primary ring while focused
 * (replacing the platform focus highlight).
 */
@Composable
fun Modifier.sumiClickable(
    shape: Shape,
    fill: Color = Color.Transparent,
    stroke: Color = Color.Transparent,
    strokeWidth: Dp = 1.dp,
    enabled: Boolean = true,
    role: Role = Role.Button,
    onClick: () -> Unit,
): Modifier {
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    return this
        .background(fill, shape)
        .border(if (focused) 2.dp else strokeWidth, if (focused) SumiC.accent else stroke, shape)
        .clickable(
            interactionSource = source,
            indication = ripple(color = SumiC.text),
            enabled = enabled,
            role = role,
            onClick = onClick,
        )
}

enum class SumiStyle { FILLED, TONAL, OUTLINED, TEXT }

/** Text button: 40dp pill inside a 48dp touch target (mirrors [Sumi.button]). [danger] uses the error colour. */
@Composable
fun SumiButton(
    label: String,
    modifier: Modifier = Modifier,
    style: SumiStyle = SumiStyle.OUTLINED,
    enabled: Boolean = true,
    visible: Dp = 40.dp,
    fontSize: TextUnit = 14.sp,
    color: Color? = null,
    padding: Dp = 24.dp,
    danger: Boolean = false,
    onClick: () -> Unit,
) {
    val tone = if (danger) SumiC.error else SumiC.accent
    val (fill, stroke, fg) = when (style) {
        SumiStyle.FILLED -> Triple(SumiC.accent, Color.Transparent, SumiC.onAccent)
        SumiStyle.TONAL -> Triple(MaterialTheme.colorScheme.secondaryContainer, Color.Transparent, MaterialTheme.colorScheme.onSecondaryContainer)
        SumiStyle.OUTLINED -> Triple(Color.Transparent, SumiC.outlineStrong, tone)
        SumiStyle.TEXT -> Triple(Color.Transparent, Color.Transparent, tone)
    }
    Box(modifier.heightIn(min = 48.dp).alpha(if (enabled) 1f else 0.4f), contentAlignment = Alignment.Center) {
        Box(
            Modifier
                .height(visible)
                .widthIn(min = 48.dp)
                .sumiClickable(CircleShape, fill, stroke, enabled = enabled, onClick = onClick)
                .padding(horizontal = padding),
            contentAlignment = Alignment.Center,
        ) {
            Text(label, style = SumiC.style(fontSize, color ?: fg, FontWeight.Medium), textAlign = TextAlign.Center)
        }
    }
}

/** M3 switch: 52x32 track inside a 48dp target (mirrors [Sumi.Switch]). */
@Composable
fun SumiSwitch(on: Boolean, onChange: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    Box(modifier.size(width = 52.dp, height = 48.dp), contentAlignment = Alignment.Center) {
        Box(
            Modifier
                .size(width = 52.dp, height = 32.dp)
                .sumiClickable(
                    CircleShape,
                    fill = if (on) SumiC.accent else SumiC.control,
                    stroke = if (on) Color.Transparent else SumiC.outlineStrong,
                    strokeWidth = 2.dp,
                    role = Role.Switch,
                ) { onChange(!on) }
                .semantics { stateDescription = if (on) "On" else "Off" },
            contentAlignment = Alignment.CenterStart,
        ) {
            Box(
                Modifier
                    .offset(x = if (on) 24.dp else 8.dp)
                    .size(if (on) 24.dp else 16.dp)
                    .background(if (on) SumiC.onAccent else SumiC.outlineStrong, CircleShape),
            )
        }
    }
}

/** M3 segmented button: equal segments sharing a 1dp outline, the selected one filled secondaryContainer (mirrors [Sumi.segmented]). */
@Composable
fun SumiSegmented(
    labels: List<String>,
    selected: Int,
    itemWidth: Dp? = null,
    onPick: (Int) -> Unit,
) {
    val container = MaterialTheme.colorScheme.secondaryContainer
    val onContainer = MaterialTheme.colorScheme.onSecondaryContainer
    Row(horizontalArrangement = Arrangement.spacedBy((-1).dp), verticalAlignment = Alignment.CenterVertically) {
        labels.forEachIndexed { i, label ->
            val on = i == selected
            val l = if (i == 0) 20.dp else 0.dp
            val r = if (i == labels.lastIndex) 20.dp else 0.dp
            Box(
                (if (itemWidth != null) Modifier.width(itemWidth) else Modifier).heightIn(min = 48.dp),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier
                        .height(40.dp)
                        .widthIn(min = 48.dp)
                        .then(if (itemWidth != null) Modifier.fillMaxWidth() else Modifier)
                        .sumiClickable(
                            RoundedCornerShape(topStart = l, bottomStart = l, topEnd = r, bottomEnd = r),
                            fill = if (on) container else Color.Transparent,
                            stroke = SumiC.outlineStrong,
                            role = Role.Tab,
                            onClick = { onPick(i) },
                        )
                        .padding(horizontal = 12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(label, style = SumiC.style(14.sp, if (on) onContainer else SumiC.text, FontWeight.Medium), textAlign = TextAlign.Center)
                }
            }
        }
    }
}

@Composable
fun Hairline(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(1.dp).background(SumiC.hair))
}

/** Label on the left, [control] on the right, 48dp tall. */
@Composable
fun SettingRow(label: String, summary: String? = null, control: @Composable () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label, style = SumiC.style(15.sp))
            if (summary != null) Text(summary, style = SumiC.style(12.sp, SumiC.meta), maxLines = 1)
        }
        Spacer(Modifier.width(8.dp))
        control()
    }
}

@Composable
fun SumiTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    placeholder: String? = null,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    keyboardOptions: androidx.compose.foundation.text.KeyboardOptions = androidx.compose.foundation.text.KeyboardOptions.Default,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier.fillMaxWidth(),
        singleLine = true,
        textStyle = SumiC.style(14.sp),
        label = { Text(label, style = SumiC.style(12.sp, SumiC.secondary)) },
        placeholder = placeholder?.let { { Text(it, style = SumiC.style(14.sp, SumiC.secondary)) } },
        visualTransformation = visualTransformation,
        keyboardOptions = keyboardOptions,
        shape = MaterialTheme.shapes.extraSmall,
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = SumiC.accent,
            unfocusedBorderColor = SumiC.outlineStrong,
            cursorColor = SumiC.accent,
            focusedContainerColor = SumiC.row,
            unfocusedContainerColor = SumiC.row,
        ),
    )
}

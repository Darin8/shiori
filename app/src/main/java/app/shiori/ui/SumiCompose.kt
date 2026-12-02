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
import androidx.compose.material3.darkColorScheme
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
 * Compose side of the "Clean (Sumi glass)" design. Colors come from [Sumi] so the setup screen and the Views-based
 * overlay (popup, tap layer, region editor) stay identical. Every control is D-pad focusable and shows the accent
 * ring while focused, since Shiori is driven from gamepads on handhelds.
 */
object SumiC {
    val ink = Color(Sumi.INK)
    val panel = Color(Sumi.PANEL)
    val row = Color(Sumi.ROW)
    val control = Color(Sumi.CONTROL)
    val segment = Color(Sumi.SEGMENT)
    val hair = Color(Sumi.HAIR)
    val outline = Color(Sumi.OUTLINE)
    val outlineStrong = Color(Sumi.OUTLINE_STRONG)
    val text = Color(Sumi.TEXT)
    val secondary = Color(Sumi.SECONDARY)
    val meta = Color(Sumi.META)
    val faint = Color(Sumi.FAINT)
    val accent = Color(Sumi.ACCENT)
    val onAccent = Color(Sumi.ON_ACCENT)
    val positive = Color(Sumi.POSITIVE)

    val plex = FontFamily(
        Font(R.font.ibm_plex_sans_jp_regular, FontWeight.Normal),
        Font(R.font.ibm_plex_sans_jp_medium, FontWeight.Medium),
        Font(R.font.ibm_plex_sans_jp_semibold, FontWeight.SemiBold),
    )

    fun style(size: TextUnit, color: Color = text, weight: FontWeight = FontWeight.Normal) =
        TextStyle(fontFamily = plex, fontSize = size, color = color, fontWeight = weight)
}

@Composable
fun SumiTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = SumiC.accent,
            onPrimary = SumiC.onAccent,
            background = SumiC.ink,
            onBackground = SumiC.text,
            surface = SumiC.panel,
            onSurface = SumiC.text,
            surfaceVariant = SumiC.row,
            onSurfaceVariant = SumiC.secondary,
            surfaceContainerHigh = SumiC.panel,
            outline = SumiC.outlineStrong,
            outlineVariant = SumiC.hair,
        ),
        content = content,
    )
}

/**
 * A clickable surface: [fill] and an optional [stroke], a light ripple, and a 2dp accent ring while focused
 * (replacing the platform focus highlight).
 */
@Composable
fun Modifier.sumiClickable(
    shape: Shape,
    fill: Color = Color.Transparent,
    stroke: Color = Color.Transparent,
    enabled: Boolean = true,
    role: Role = Role.Button,
    onClick: () -> Unit,
): Modifier {
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    return this
        .background(fill, shape)
        .border(if (focused) 2.dp else 1.dp, if (focused) SumiC.accent else stroke, shape)
        .clickable(
            interactionSource = source,
            indication = ripple(color = Color.White),
            enabled = enabled,
            role = role,
            onClick = onClick,
        )
}

enum class SumiStyle { FILLED, OUTLINED, GHOST, CONTROL, ACCENT_OUTLINE }

/** Text button, 40dp touch target around a [visible]-tall pill (mirrors [Sumi.button]). */
@Composable
fun SumiButton(
    label: String,
    modifier: Modifier = Modifier,
    style: SumiStyle = SumiStyle.OUTLINED,
    enabled: Boolean = true,
    visible: Dp = 34.dp,
    fontSize: TextUnit = 14.sp,
    color: Color? = null,
    padding: Dp = 14.dp,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(9.dp)
    val (fill, stroke, fg) = when (style) {
        SumiStyle.FILLED -> Triple(SumiC.accent, Color.Transparent, SumiC.onAccent)
        SumiStyle.OUTLINED -> Triple(Color.Transparent, SumiC.outlineStrong, SumiC.text)
        SumiStyle.GHOST -> Triple(Color.Transparent, Color.Transparent, SumiC.secondary)
        SumiStyle.CONTROL -> Triple(SumiC.control, Color.Transparent, SumiC.text)
        SumiStyle.ACCENT_OUTLINE -> Triple(Color.Transparent, SumiC.accent, SumiC.accent)
    }
    Box(modifier.heightIn(min = 40.dp).alpha(if (enabled) 1f else 0.4f), contentAlignment = Alignment.Center) {
        Box(
            Modifier
                .height(visible)
                .widthIn(min = 40.dp)
                .sumiClickable(shape, fill, stroke, enabled, onClick = onClick)
                .padding(horizontal = padding),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                label,
                style = SumiC.style(fontSize, color ?: fg, if (style == SumiStyle.FILLED) FontWeight.SemiBold else FontWeight.Normal),
                textAlign = TextAlign.Center,
            )
        }
    }
}

/** 36x22 track inside a 40dp target: accent when on (mirrors [Sumi.Switch]). */
@Composable
fun SumiSwitch(on: Boolean, onChange: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    Box(modifier.size(40.dp), contentAlignment = Alignment.Center) {
        Box(
            Modifier
                .size(width = 40.dp, height = 28.dp)
                .sumiClickable(RoundedCornerShape(14.dp), role = Role.Switch) { onChange(!on) }
                .semantics { stateDescription = if (on) "On" else "Off" },
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier.size(width = 36.dp, height = 22.dp).background(if (on) SumiC.accent else SumiC.outlineStrong, CircleShape),
                contentAlignment = Alignment.CenterStart,
            ) {
                Box(
                    Modifier
                        .offset(x = if (on) 17.dp else 3.dp)
                        .size(16.dp)
                        .background(if (on) SumiC.onAccent else SumiC.secondary, CircleShape),
                )
            }
        }
    }
}

/** Equal choices in a pill; the selected one is accent-filled, or accent-outlined when [outlined] (mirrors [Sumi.segmented]). */
@Composable
fun SumiSegmented(
    labels: List<String>,
    selected: Int,
    outlined: Boolean = false,
    itemWidth: Dp? = null,
    onPick: (Int) -> Unit,
) {
    val inner: @Composable RowScope.() -> Unit = {
        labels.forEachIndexed { i, label ->
            val on = i == selected
            if (outlined) {
                SumiButton(
                    label,
                    modifier = if (itemWidth != null) Modifier.width(itemWidth) else Modifier,
                    style = SumiStyle.OUTLINED,
                    visible = 32.dp,
                    padding = 0.dp,
                    color = if (on) SumiC.text else SumiC.secondary,
                    onClick = { onPick(i) },
                )
            } else {
                SumiButton(
                    label,
                    style = if (on) SumiStyle.FILLED else SumiStyle.GHOST,
                    visible = 32.dp,
                    onClick = { onPick(i) },
                )
            }
        }
    }
    if (outlined) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically, content = inner)
    } else {
        Row(
            Modifier.height(38.dp).background(SumiC.segment, RoundedCornerShape(11.dp)).padding(horizontal = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
            content = inner,
        )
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
        placeholder = placeholder?.let { { Text(it, style = SumiC.style(14.sp, SumiC.faint)) } },
        visualTransformation = visualTransformation,
        keyboardOptions = keyboardOptions,
        shape = RoundedCornerShape(9.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = SumiC.accent,
            unfocusedBorderColor = SumiC.outline,
            cursorColor = SumiC.accent,
            focusedContainerColor = SumiC.row,
            unfocusedContainerColor = SumiC.row,
        ),
    )
}

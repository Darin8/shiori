package app.shiori.ui

import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.shiori.R

/** The Plex Sans JP family behind every type role in [SumiTheme]. */
private val plex = FontFamily(
    Font(R.font.ibm_plex_sans_jp_regular, FontWeight.Normal),
    Font(R.font.ibm_plex_sans_jp_medium, FontWeight.Medium),
    Font(R.font.ibm_plex_sans_jp_semibold, FontWeight.SemiBold),
)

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
    val f = plex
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
 * Draws a 2dp primary ring around the element while it (or something inside it) has focus. Shiori is driven from
 * gamepads on handhelds, and M3's focus state layer is too faint on dark surfaces.
 */
fun Modifier.focusRing(shape: Shape): Modifier = composed {
    var focused by remember { mutableStateOf(false) }
    val ring = if (focused) Modifier.border(2.dp, MaterialTheme.colorScheme.primary, shape) else Modifier
    this.onFocusChanged { focused = it.hasFocus }.then(ring)
}

/**
 * Bottom padding for the part of the keyboard that covers this element. [imePadding] pads by the whole keyboard height,
 * which is too much for content that ends above something else (the navigation bar): it left an empty band above the
 * keyboard. This measures the gap between the element's bottom and the window's and pads only by what overlaps.
 */
fun Modifier.keyboardPadding(): Modifier = composed {
    val density = LocalDensity.current
    val keyboard = WindowInsets.ime.getBottom(density)
    val root = LocalView.current.rootView
    var gapBelow by remember { mutableIntStateOf(0) }
    this.onGloballyPositioned { gapBelow = (root.height - it.boundsInWindow().bottom).toInt().coerceAtLeast(0) }
        .padding(bottom = with(density) { (keyboard - gapBelow).coerceAtLeast(0).toDp() })
}

/** Insets left over for a screen's content: the navigation suite already covers the edge it sits on. */
val LocalContentInsets = compositionLocalOf<WindowInsets> { WindowInsets(0) }

/** Window width in dp (the window, not the display: it follows split screen and folding). */
@Composable
fun windowWidthDp(): Int = LocalConfiguration.current.screenWidthDp

/** Window widths (dp) where the layouts change. */
object WindowBreakpoints {
    /** Narrower than this is compact: 16dp margins, phone navigation. From here on it is medium or wider. */
    const val COMPACT_MAX = 600
    /** From this width the list and its detail sit side by side. */
    const val TWO_PANE = 840
}

/** 16dp screen margins below [WindowBreakpoints.COMPACT_MAX], 24dp from there on. */
@Composable
fun screenMargin(): Dp = if (windowWidthDp() >= WindowBreakpoints.COMPACT_MAX) 24.dp else 16.dp

package app.shiori.ui

import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.StateListDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import app.shiori.R

/** dp to px, truncated: the sizing the popups and cards use (their snapshot tests pin it). */
fun Context.dpFloor(v: Int): Int = (v * resources.displayMetrics.density).toInt()

/** dp to px, rounded: for hit areas and handles that must not lose a pixel. */
fun Context.dpRound(v: Int): Int = Math.round(v * resources.displayMetrics.density)

/** Material 3 colour roles as ARGB ints. [Sumi.DARK] and [Sumi.LIGHT] are the only places the values live. */
data class SumiPalette(
    val primary: Int, val onPrimary: Int, val primaryContainer: Int, val onPrimaryContainer: Int,
    val secondary: Int, val onSecondary: Int, val secondaryContainer: Int, val onSecondaryContainer: Int,
    val tertiary: Int, val onTertiary: Int, val tertiaryContainer: Int, val onTertiaryContainer: Int,
    val error: Int, val onError: Int, val errorContainer: Int, val onErrorContainer: Int,
    val surface: Int, val onSurface: Int, val surfaceVariant: Int, val onSurfaceVariant: Int,
    val surfaceDim: Int, val surfaceBright: Int,
    val surfaceContainerLowest: Int, val surfaceContainerLow: Int, val surfaceContainer: Int,
    val surfaceContainerHigh: Int, val surfaceContainerHighest: Int,
    val outline: Int, val outlineVariant: Int,
    val inverseSurface: Int, val inverseOnSurface: Int, val inversePrimary: Int,
    val scrim: Int,
) {
    /** [color] with its alpha set to [alpha] (0..1). */
    fun withAlpha(color: Int, alpha: Float): Int =
        Color.argb(Math.round(alpha * 255f), Color.red(color), Color.green(color), Color.blue(color))
}

/** Design tokens (colour roles, shape scale, type) and the few Views widgets built from them. */
object Sumi {
    private fun h(rgb: Int) = rgb or (0xFF shl 24)

    val DARK = SumiPalette(
        primary = h(0x8DB8FF), onPrimary = h(0x0E1420), primaryContainer = h(0x2C3A55), onPrimaryContainer = h(0xD6E3FF),
        secondary = h(0xB4C0D4), onSecondary = h(0x1E2633), secondaryContainer = h(0x2E3542), onSecondaryContainer = h(0xD8E0EE),
        tertiary = h(0x7FD1B9), onTertiary = h(0x0B2A22), tertiaryContainer = h(0x1F4A3E), onTertiaryContainer = h(0xA8F0DA),
        error = h(0xFFB4AB), onError = h(0x690005), errorContainer = h(0x93000A), onErrorContainer = h(0xFFDAD6),
        surface = h(0x15171C), onSurface = h(0xE9ECF2), surfaceVariant = h(0x22262F), onSurfaceVariant = h(0x9AA3B2),
        surfaceDim = h(0x111317), surfaceBright = h(0x2E333D),
        surfaceContainerLowest = h(0x0F1115), surfaceContainerLow = h(0x1B1E25), surfaceContainer = h(0x1F232B),
        surfaceContainerHigh = h(0x22262F), surfaceContainerHighest = h(0x2A2F39),
        outline = h(0x6B7383), outlineVariant = h(0x343A46),
        inverseSurface = h(0xE9ECF2), inverseOnSurface = h(0x2A2E36), inversePrimary = h(0x2F5DA8),
        scrim = h(0x000000),
    )

    val LIGHT = SumiPalette(
        primary = h(0x2F5DA8), onPrimary = h(0xFFFFFF), primaryContainer = h(0xD8E4FF), onPrimaryContainer = h(0x0F2A5C),
        secondary = h(0x565F71), onSecondary = h(0xFFFFFF), secondaryContainer = h(0xDAE2F5), onSecondaryContainer = h(0x131C2B),
        tertiary = h(0x22695A), onTertiary = h(0xFFFFFF), tertiaryContainer = h(0xA9EED9), onTertiaryContainer = h(0x002019),
        error = h(0xBA1A1A), onError = h(0xFFFFFF), errorContainer = h(0xFFDAD6), onErrorContainer = h(0x410002),
        surface = h(0xF8F9FC), onSurface = h(0x1A1C21), surfaceVariant = h(0xE1E4EC), onSurfaceVariant = h(0x444955),
        surfaceDim = h(0xD8DAE0), surfaceBright = h(0xF8F9FC),
        surfaceContainerLowest = h(0xFFFFFF), surfaceContainerLow = h(0xF2F4F8), surfaceContainer = h(0xECEEF3),
        surfaceContainerHigh = h(0xE6E8EE), surfaceContainerHighest = h(0xE0E3E9),
        outline = h(0x747987), outlineVariant = h(0xC4C7D0),
        inverseSurface = h(0x2E3036), inverseOnSurface = h(0xEFF0F6), inversePrimary = h(0x8DB8FF),
        scrim = h(0x000000),
    )

    /** The palette for the phone's current dark/light setting. */
    fun palette(ctx: Context): SumiPalette =
        if (ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES) DARK else LIGHT

    // Shape scale in dp ("full" is height / 2).
    const val XS = 4f
    const val S = 8f
    const val M = 12f
    const val L = 16f
    const val XL = 28f

    fun font(ctx: Context, weight: Int = 400): Typeface =
        Typeface.create(ctx.resources.getFont(R.font.ibm_plex_sans_jp), weight, false)

    fun dp(ctx: Context, v: Float) = v * ctx.resources.displayMetrics.density

    /** [d] drawn [visibleDp] tall, centred in a [boxDp]-tall hit area. */
    fun inset(ctx: Context, d: Drawable, boxDp: Float, visibleDp: Float): Drawable {
        val v = Math.max(0, Math.round(dp(ctx, (boxDp - visibleDp) / 2f)))
        return if (v == 0) d else InsetDrawable(d, 0, v, 0, v)
    }

    private fun uniform(r: Float) = FloatArray(8) { r }

    fun shape(fill: Int, radiusPx: Float, stroke: Int = 0, strokePx: Int = 0) = shape(fill, uniform(radiusPx), stroke, strokePx)

    /** [radii] is the 8-value per-corner array of [GradientDrawable.setCornerRadii]. */
    fun shape(fill: Int, radii: FloatArray, stroke: Int = 0, strokePx: Int = 0) = GradientDrawable().apply {
        cornerRadii = radii
        setColor(fill)
        if (strokePx > 0) setStroke(strokePx, stroke)
    }

    /** Surface that shows a 2dp primary ring while focused (gamepad D-pad) and a ripple while pressed. */
    fun interactive(
        ctx: Context, pal: SumiPalette, fill: Int, radii: FloatArray, stroke: Int = 0, strokePx: Int = 0,
        ripple: Int = pal.withAlpha(pal.onSurface, 0.16f),
    ): Drawable {
        val ring = Math.round(dp(ctx, 2f))
        val states = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), shape(fill, radii, pal.primary, ring))
            addState(intArrayOf(), shape(fill, radii, stroke, strokePx))
        }
        return RippleDrawable(ColorStateList.valueOf(ripple), states, null)
    }

    fun interactive(ctx: Context, pal: SumiPalette, fill: Int, radiusPx: Float, stroke: Int = 0, strokePx: Int = 0): Drawable =
        interactive(ctx, pal, fill, uniform(radiusPx), stroke, strokePx)

    enum class Style { FILLED, TONAL, OUTLINED, TEXT }

    /**
     * Applies a button [style] to [tv]: pill container [visibleDp] tall inside a [heightDp] touch target, label
     * 14sp Medium. [danger] swaps primary for the error colour (OUTLINED/TEXT); [labelColor] overrides the label.
     */
    fun styleButton(
        tv: TextView, pal: SumiPalette, style: Style, heightDp: Int = 48, visibleDp: Float = 40f, sp: Float = 14f,
        padDp: Int = 24, danger: Boolean = false, labelColor: Int? = null,
    ) {
        val ctx = tv.context
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
        tv.gravity = Gravity.CENTER
        tv.typeface = font(ctx, 500)
        val accent = if (danger) pal.error else pal.primary
        tv.setTextColor(
            labelColor ?: when (style) {
                Style.FILLED -> pal.onPrimary
                Style.TONAL -> pal.onSecondaryContainer
                else -> accent
            },
        )
        tv.minHeight = Math.round(dp(ctx, heightDp.toFloat()))
        tv.minWidth = Math.round(dp(ctx, 48f))
        tv.isFocusable = true
        tv.isClickable = true
        tv.defaultFocusHighlightEnabled = false
        val r = uniform(dp(ctx, visibleDp / 2f))
        val one = Math.round(dp(ctx, 1f))
        var bg: Drawable = when (style) {
            Style.FILLED -> interactive(ctx, pal, pal.primary, r, ripple = pal.withAlpha(pal.onPrimary, 0.16f))
            Style.TONAL -> interactive(ctx, pal, pal.secondaryContainer, r)
            Style.OUTLINED -> interactive(ctx, pal, Color.TRANSPARENT, r, pal.outline, one, ripple = pal.withAlpha(accent, 0.16f))
            Style.TEXT -> interactive(ctx, pal, Color.TRANSPARENT, r, ripple = pal.withAlpha(accent, 0.16f))
        }
        if (visibleDp < heightDp) bg = inset(ctx, bg, heightDp.toFloat(), visibleDp)
        tv.background = bg
        val side = Math.round(dp(ctx, padDp.toFloat()))
        tv.setPadding(side, 0, side, 0) // a drawable's own padding must not replace ours
    }

    /** A text button: 40dp pill in a 48dp touch target (see [styleButton]). */
    fun button(
        ctx: Context, pal: SumiPalette, label: String, style: Style = Style.OUTLINED, danger: Boolean = false,
        heightDp: Int = 48, visibleDp: Float = 40f, sp: Float = 14f, padDp: Int = 24, onClick: () -> Unit,
    ): TextView = TextView(ctx).apply {
        text = label
        styleButton(this, pal, style, heightDp, visibleDp, sp, padDp, danger)
        setOnClickListener { onClick() }
    }

    /** M3 switch: 52x32dp track inside a 48dp target. */
    class Switch(context: Context, private val pal: SumiPalette) : View(context) {
        var onChange: ((Boolean) -> Unit)? = null
        var isOn = false
            set(v) { field = v; invalidate() }
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val d = resources.displayMetrics.density

        init {
            isFocusable = true
            isClickable = true
            defaultFocusHighlightEnabled = false
            minimumWidth = (52 * d).toInt()
            minimumHeight = (48 * d).toInt()
            setOnClickListener { isOn = !isOn; onChange?.invoke(isOn) }
            background = InsetDrawable(
                interactive(context, pal, Color.TRANSPARENT, 16 * d),
                0, (8 * d).toInt(), 0, (8 * d).toInt(),
            )
        }

        override fun onMeasure(w: Int, h: Int) {
            setMeasuredDimension((52 * d).toInt(), (48 * d).toInt())
        }

        override fun onDraw(c: Canvas) {
            val tw = 52 * d
            val th = 32 * d
            val l = (width - tw) / 2f
            val t = (height - th) / 2f
            paint.style = Paint.Style.FILL
            paint.color = if (isOn) pal.primary else pal.surfaceContainerHighest
            c.drawRoundRect(RectF(l, t, l + tw, t + th), th / 2, th / 2, paint)
            if (!isOn) {
                val sw = 2 * d
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = sw
                paint.color = pal.outline
                c.drawRoundRect(RectF(l + sw / 2, t + sw / 2, l + tw - sw / 2, t + th - sw / 2), th / 2, th / 2, paint)
                paint.style = Paint.Style.FILL
            }
            paint.color = if (isOn) pal.onPrimary else pal.outline
            val cx = if (isOn) l + tw - 4 * d - 12 * d else l + 16 * d
            c.drawCircle(cx, t + th / 2, (if (isOn) 12 else 8) * d, paint)
        }
    }

    /** M3 segmented button: equal segments with a shared 1dp outline; the selected one is secondaryContainer. */
    fun segmented(
        ctx: Context, pal: SumiPalette, labels: List<String>, selected: Int, tagPrefix: String,
        widthDp: Int? = null, onPick: (Int) -> Unit,
    ): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        val one = Math.round(dp(ctx, 1f))
        val full = dp(ctx, 20f)
        labels.forEachIndexed { i, label ->
            val on = i == selected
            val first = i == 0
            val last = i == labels.lastIndex
            val b = TextView(ctx).apply {
                text = label
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                gravity = Gravity.CENTER
                typeface = font(ctx, 500)
                setTextColor(if (on) pal.onSecondaryContainer else pal.onSurface)
                minHeight = Math.round(dp(ctx, 48f))
                isFocusable = true
                isClickable = true
                defaultFocusHighlightEnabled = false
                val l = if (first) full else 0f
                val r = if (last) full else 0f
                background = inset(
                    ctx,
                    interactive(ctx, pal, if (on) pal.secondaryContainer else Color.TRANSPARENT, floatArrayOf(l, l, r, r, r, r, l, l), pal.outline, one),
                    48f, 40f,
                )
                val side = Math.round(dp(ctx, 12f))
                setPadding(side, 0, side, 0)
                tag = "$tagPrefix$i"
                setOnClickListener { onPick(i) }
            }
            val lp = LinearLayout.LayoutParams(
                if (widthDp != null) Math.round(dp(ctx, widthDp.toFloat())) else 0, -2, if (widthDp != null) 0f else 1f,
            )
            if (i > 0) lp.leftMargin = -one // neighbours share one border
            addView(b, lp)
        }
    }
}

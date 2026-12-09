package app.shiori.book

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import app.shiori.overlay.EntryPopup
import app.shiori.overlay.popupWidth
import app.shiori.ui.Sumi
import app.shiori.ui.SumiPalette
import app.shiori.ui.dpFloor

/**
 * Swallows the rest of a touch gesture whose first touch closed a card: the page underneath must not see a tap that
 * only dismissed something (it would toggle the bars). One gesture = DOWN until UP/CANCEL.
 */
class TouchSwallow {
    var active = false
        private set

    /** A DOWN that closed a card starts swallowing. */
    fun begin() { active = true }

    /** UP or CANCEL: the gesture is over. Returns whether one was being swallowed. */
    fun end(): Boolean = active.also { active = false }

    /** Whether the card layer takes the touch itself: while a card is shown or the closing gesture is still running. */
    fun consumes(cardShown: Boolean) = cardShown || active
}

/** The text of the "nothing found" card: the tapped character and up to [max] - 1 after it, on one line. */
fun noMatchMessage(paragraph: String, index: Int, max: Int = 6): String {
    val at = index.coerceIn(0, maxOf(0, paragraph.length - 1))
    val snippet = paragraph.substring(at, minOf(paragraph.length, at + max)).replace(Regex("\\s+"), " ").trim()
    return "No match for 「$snippet」"
}

const val NO_DICTIONARY_MESSAGE = "No dictionary yet. Import one under Dictionaries on the main screen."

/**
 * A small card in the dictionary popup's look (surfaceContainerHigh, outlineVariant, 12dp corners, Plex Sans JP): used for the reader's
 * notes. [fixedWidth] gives it the popup's width, otherwise it wraps its text
 * up to that width.
 */
class ReaderCard(private val context: Context, private val pal: SumiPalette, fixedWidth: Boolean) {
    private val metrics = context.resources.displayMetrics
    private val density = metrics.density
    private fun dp(v: Int) = context.dpFloor(v)
    private val cardWidth = popupWidth(metrics.widthPixels, density)
    private val regular = Sumi.font(context, 400)
    private val semibold = Sumi.font(context, 600)

    private val body = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(18), dp(12), dp(18), dp(12))
        background = GradientDrawable().apply {
            cornerRadius = dp(Sumi.M.toInt()).toFloat()
            setColor(pal.surfaceContainerHigh)
            setStroke(dp(1), pal.outlineVariant)
        }
        elevation = dp(8).toFloat()
    }

    /** Card plus transparent padding for its shadow, like the popup window. */
    val view: View = object : LinearLayout(context) {
        // Not named `width`: inside a View that is View.getWidth(), 0 until the first layout.
        override fun onMeasure(w: Int, h: Int) {
            val spec = if (fixedWidth) MeasureSpec.makeMeasureSpec(cardWidth, MeasureSpec.EXACTLY)
            else MeasureSpec.makeMeasureSpec(cardWidth, MeasureSpec.AT_MOST)
            super.onMeasure(spec, h)
        }
    }.apply {
        val pad = dp(EntryPopup.SHADOW_PAD_DP)
        setPadding(pad, pad, pad, pad)
        clipChildren = false
        clipToPadding = false
        addView(body, LinearLayout.LayoutParams(-1, -2))
    }

    fun text(sp: Float, color: Int, weight: Int = 400, topDp: Int = 0): TextView =
        TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
            setTextColor(color)
            typeface = if (weight >= 600) semibold else regular
            body.addView(this, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(topDp) })
        }

    fun rule(topDp: Int = 10) {
        body.addView(View(context).apply { setBackgroundColor(pal.outlineVariant) }, LinearLayout.LayoutParams(-1, 1).apply { topMargin = dp(topDp) })
    }

    fun button(label: String, topDp: Int = 8, onClick: () -> Unit): TextView =
        Sumi.button(context, pal, label, Sumi.Style.TONAL, onClick = onClick).apply {
            body.addView(this, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(topDp); gravity = Gravity.END })
        }

    companion object {
        /** A one-message card ("No match for …"). */
        fun note(context: Context, pal: SumiPalette, message: String): ReaderCard = ReaderCard(context, pal, false).apply {
            text(14f, pal.onSurface).apply { text = message; setLineSpacing(0f, 1.1f) }
        }
    }
}

/** What popupHost currently shows. */
enum class CardKind { Popup, Note }

/**
 * Whether a touch outside the card is eaten (the card closes and the page never sees the gesture). A note is only
 * information, so a tap that closes it goes through to the page as a normal tap.
 */
fun swallowsClosingTap(kind: CardKind) = kind != CardKind.Note

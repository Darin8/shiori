package app.shiori.book

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import app.shiori.overlay.EntryPopup
import app.shiori.overlay.LineTranslation
import app.shiori.overlay.popupWidth
import app.shiori.ui.Sumi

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
const val NO_TRANSLATION_MODEL_MESSAGE = "No translation model yet. Download one in Settings → Translate lines on the main screen."

/**
 * A small card in the dictionary popup's look (panel colour, outline, 14dp corners, Plex Sans JP): used for the reader's
 * notes and for the translation of a selection. [fixedWidth] gives it the popup's width, otherwise it wraps its text
 * up to that width.
 */
class ReaderCard(private val context: Context, fixedWidth: Boolean) {
    private val metrics = context.resources.displayMetrics
    private val density = metrics.density
    private fun dp(v: Int) = (v * density).toInt()
    private val cardWidth = popupWidth(metrics.widthPixels, density)
    private val regular = Sumi.font(context, 400)
    private val semibold = Sumi.font(context, 600)

    private val body = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(18), dp(12), dp(18), dp(12))
        background = GradientDrawable().apply {
            cornerRadius = dp(14).toFloat()
            setColor(Color.argb(230, 0x15, 0x17, 0x1C))
            setStroke(dp(1), Sumi.OUTLINE)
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
        body.addView(View(context).apply { setBackgroundColor(Sumi.HAIR) }, LinearLayout.LayoutParams(-1, 1).apply { topMargin = dp(topDp) })
    }

    fun button(label: String, topDp: Int = 8, onClick: () -> Unit): TextView =
        TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTextColor(Sumi.TEXT)
            typeface = semibold
            gravity = Gravity.CENTER
            minHeight = dp(44)
            minWidth = dp(72)
            setPadding(dp(16), 0, dp(16), 0)
            background = GradientDrawable().apply { cornerRadius = dp(10).toFloat(); setColor(Sumi.CONTROL) }
            text = label
            setOnClickListener { onClick() }
            body.addView(this, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(topDp); gravity = Gravity.END })
        }

    companion object {
        /** A one-message card ("No match for …"). */
        fun note(context: Context, message: String): ReaderCard = ReaderCard(context, false).apply {
            text(14f, Color.parseColor("#C9D0DB")).apply { text = message; setLineSpacing(0f, 1.1f) }
        }
    }
}

/** The translation of a selected passage: the Japanese (4 lines at most), then the translation or why there is none. */
class TranslationCard(private val context: Context, source: String, noModel: Boolean) {
    private val card = ReaderCard(context, true)
    val view: View get() = card.view

    private var translation: String? = null
    private val line: TextView?
    private val copy: TextView?

    init {
        if (noModel) {
            card.text(14f, Color.parseColor("#C9D0DB")).apply { text = NO_TRANSLATION_MODEL_MESSAGE; setLineSpacing(0f, 1.1f) }
            line = null
            copy = null
        } else {
            card.text(15f, Sumi.TEXT).apply { text = source; maxLines = 4; ellipsize = TextUtils.TruncateAt.END; setLineSpacing(0f, 1.1f) }
            card.rule()
            line = card.text(14f, Sumi.META, topDp = 8).apply { setLineSpacing(0f, 1.1f) }
            copy = card.button("Copy") { copyTranslation() }.apply { visibility = View.GONE }
            set(LineTranslation.Pending)
        }
    }

    fun set(t: LineTranslation) {
        val l = line ?: return
        when (t) {
            LineTranslation.Hidden -> l.text = ""
            LineTranslation.Pending -> { l.text = "Translating…"; l.setTextColor(Sumi.META) }
            is LineTranslation.Done -> { l.text = t.text; l.setTextColor(Color.parseColor("#C9D0DB")); translation = t.text }
            is LineTranslation.Failed -> { l.text = t.reason; l.setTextColor(Sumi.META) }
        }
        copy?.visibility = if (t is LineTranslation.Done) View.VISIBLE else View.GONE
        copy?.text = "Copy"
    }

    private fun copyTranslation() {
        val t = translation ?: return
        (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
            .setPrimaryClip(ClipData.newPlainText("Translation", t))
        copy?.text = "Copied"
    }
}

/** What popupHost currently shows. */
enum class CardKind { Popup, Note, Translation }

/**
 * Whether a touch outside the card is eaten (the card closes and the page never sees the gesture). A note is only
 * information, so a tap that closes it goes through to the page as a normal tap.
 */
fun swallowsClosingTap(kind: CardKind) = kind != CardKind.Note

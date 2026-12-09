package app.shiori.book

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.RectF
import android.os.Handler
import android.util.Log
import android.view.MotionEvent
import android.view.View
import android.webkit.WebView
import android.widget.FrameLayout
import app.shiori.anki.AnkiAddFlow
import app.shiori.dict.DictionaryDb
import app.shiori.dict.Lookup
import app.shiori.dict.LookupResult
import app.shiori.layout.Sentences
import app.shiori.overlay.AddState
import app.shiori.overlay.Box
import app.shiori.overlay.EntryPopup
import app.shiori.overlay.HeightLimited
import app.shiori.overlay.LineTranslation
import app.shiori.overlay.placePopup
import app.shiori.overlay.popupHeightCap
import app.shiori.translate.TranslationController
import app.shiori.translate.lineTranslation
import app.shiori.ui.SumiPalette
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The reader's lookup card: a tap on a word looks it up, shows the dictionary popup (or a short note when nothing is
 * found) over the page inside [view], and handles the Add to Anki and translation under the entry. The activity puts
 * [view] over the WebView and asks it about touches, keys and the back gesture.
 */
internal class ReaderPopupController(
    private val activity: Activity,
    private val web: WebView,
    private val lookup: Lookup,
    private val dictionaryDb: DictionaryDb,
    private val translation: TranslationController,
    private val anki: AnkiAddFlow,
    private val scope: CoroutineScope,
    private val main: Handler,
    private val palette: () -> SumiPalette,
    private val evaluate: (String) -> Unit,
    /** Called when a card appears or goes, so the activity can take or give up the back gesture. */
    private val onCardChanged: () -> Unit,
) {
    private var popup: EntryPopup? = null
    /** Whatever card [view] shows (dictionary popup or note), for hit-testing; null when none. */
    private var card: View? = null
    private var cardKind = CardKind.Popup
    private val swallow = TouchSwallow()
    private var tapSeq = 0

    val hasCard: Boolean get() = card != null

    /** Holds the card over the page. A touch outside the card closes it and is not passed on, like the game overlay. */
    val view: FrameLayout = object : FrameLayout(activity) {
        // The whole gesture is swallowed (not just the DOWN), or the page would get the UP/MOVE of a touch it never saw start.
        // A note is the exception: it closes and the tap falls through to the page, whole gesture included.
        override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
            if (ev.actionMasked != MotionEvent.ACTION_DOWN) return false
            val c = card ?: return false
            // The card is placed with translation, so test against x/y (which include it), not left/top.
            val inside = ev.x >= c.x && ev.x <= c.x + c.width && ev.y >= c.y && ev.y <= c.y + c.height
            if (inside) return false
            val swallowed = swallowsClosingTap(cardKind)
            if (swallowed) swallow.begin()
            closePopup()
            return swallowed
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            val consume = swallow.consumes(card != null)
            if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
                if (swallow.end() && card == null) visibility = View.GONE
            }
            return consume
        }
    }.apply { visibility = View.GONE }

    /** A key for the open dictionary popup (gamepad navigation); true when it took it. */
    fun onKey(keyCode: Int): Boolean = popup?.onKey(keyCode) ?: false

    /** [cssRect] is the tapped character in CSS pixels of the page. */
    fun onTap(paragraph: String, index: Int, before: String, cssRect: RectF) {
        closePopup()
        val seq = ++tapSeq
        scope.launch(Dispatchers.Default) {
            val results = try { lookup.at(paragraph, index) } catch (e: Exception) { Log.e(TAG, "lookup failed", e); emptyList() }
            // Nothing found: say why, once per tap and off the main thread (the dictionary list is a database read).
            val note = if (results.isNotEmpty()) null else {
                val none = try { dictionaryDb.dictionaries().isEmpty() } catch (e: Exception) { false }
                if (none) NO_DICTIONARY_MESSAGE else noMatchMessage(paragraph, index)
            }
            main.post {
                if (seq != tapSeq || activity.isDestroyed) return@post
                if (results.isNotEmpty()) showPopup(paragraph, index, before, cssRect, results)
                else if (note != null) showNote(note, cssRect)
            }
        }
    }

    private fun showPopup(paragraph: String, index: Int, before: String, cssRect: RectF, results: List<LookupResult>) {
        val word = cssBox(cssRect)
        // The card shows the sentence, not the whole paragraph; the match index moves with it.
        val range = Sentences.rangeAround(paragraph, index)
        val sentence = if (range.isEmpty()) paragraph else paragraph.substring(range.first, range.last + 1)
        val sentenceStart = if (range.isEmpty()) 0 else range.first

        lateinit var p: EntryPopup
        p = EntryPopup(activity, results, AddState.CHECKING, onAdd = { r -> add(p, sentence, index - sentenceStart, r) }, pal = palette())
        p.onClose = { closePopup() }
        p.onIndexChanged = { r ->
            evaluate("Reader.highlight(${r.matched.length})")
            p.setAddState(AddState.CHECKING)
            check(p, r)
        }
        popup = p
        attachCard(p.view, CardKind.Popup, word) { popup === p }
        evaluate("Reader.highlight(${results[0].matched.length})")
        check(p, results[0])
        translate(p, sentence.trim(), ReaderContext.forSentence(before, paragraph, sentenceStart))
    }

    /** Puts [v] in [view] next to [word] (frame px) and keeps it placed while [current] holds. */
    private fun attachCard(v: View, kind: CardKind, word: Box, current: () -> Boolean) {
        card = v
        onCardChanged()
        cardKind = kind
        // A tall entry scrolls inside the room above or below the word instead of covering it; the cap depends on the word
        // alone, so the card's own height cannot make it flip (and it is set before the first measure, outside a layout pass).
        (v as? HeightLimited)?.limitHeight(
            if (web.height > 0) popupHeightCap(web.height, word, minBand = (MIN_CARD_BAND_DP * activity.resources.displayMetrics.density).toInt()) else null,
        )
        view.removeAllViews()
        view.addView(v, FrameLayout.LayoutParams(-2, -2))
        view.visibility = View.VISIBLE
        v.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            if (current()) {
                val pos = placePopup(view.width, view.height, word, v.width, v.height)
                v.translationX = pos.left.toFloat()
                v.translationY = pos.top.toFloat()
            }
        }
    }

    private fun cssBox(r: RectF): Box {
        val d = activity.resources.displayMetrics.density
        return Box(r.left * d, r.top * d, r.right * d, r.bottom * d)
    }

    /** A transient message card near [cssRect]; any tap closes it (and still reaches the page), and it goes by itself after about 2 s. */
    fun showNote(message: String, cssRect: RectF) {
        val v = ReaderCard.note(activity, palette(), message).view
        attachCard(v, CardKind.Note, cssBox(cssRect)) { card === v }
        scope.launch {
            delay(NOTE_MS)
            if (card === v && !activity.isDestroyed) closePopup()
        }
    }

    fun closePopup() {
        if (popup == null && card == null) return
        tapSeq++
        popup = null
        card = null
        onCardChanged()
        view.removeAllViews()
        // Stay in place until the gesture that closed the card ends, or the view would lose its remaining events.
        if (!swallow.active) view.visibility = View.GONE
        evaluate("Reader.clearHighlight()")
    }

    private fun translate(p: EntryPopup, sentence: String, context: String) {
        if (!translation.settings.showInPopup || sentence.isEmpty()) return
        scope.launch(Dispatchers.IO) {
            if (!translation.canTranslate()) return@launch
            main.post { if (popup === p) p.setTranslation(LineTranslation.Pending) }
            val shown = lineTranslation { translation.translateInBook(sentence, context) }
            main.post { if (popup === p) p.setTranslation(shown) }
        }
    }

    private fun check(p: EntryPopup, r: LookupResult) {
        scope.launch {
            val (state, label) = anki.state(r)
            main.post { if (popup === p && p.current() === r) p.setAddState(state, label) }
        }
    }

    /** The card's picture is the page as it looks now, popup excluded. */
    private fun add(p: EntryPopup, sentence: String, matchStart: Int, r: LookupResult) {
        val shot = Bitmap.createBitmap(web.width.coerceAtLeast(1), web.height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        web.draw(Canvas(shot).apply { drawColor(palette().surface) })
        scope.launch {
            val added = try { anki.add(r, sentence, matchStart, shot) } finally { shot.recycle() }
            main.post {
                if (popup !== p || p.current() !== r) return@post
                if (added) p.setAddState(AddState.ADDED) else p.setAddState(AddState.UNAVAILABLE, "Add failed")
            }
        }
    }

    private companion object {
        const val TAG = "Shiori"
        const val NOTE_MS = 2000L

        /** Least free height above or below the tapped word worth shrinking a dictionary card into; otherwise it sits beside the word. */
        const val MIN_CARD_BAND_DP = 200
    }
}

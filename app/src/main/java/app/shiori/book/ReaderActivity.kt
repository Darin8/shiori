package app.shiori.book

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.res.Configuration
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.RectF
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import app.shiori.R
import app.shiori.container
import app.shiori.prefs.AppPrefs
import app.shiori.anki.AnkiTarget
import app.shiori.anki.CardInput
import app.shiori.dict.LookupResult
import app.shiori.layout.Sentences
import app.shiori.overlay.AddState
import app.shiori.overlay.Box
import app.shiori.overlay.EntryPopup
import app.shiori.overlay.HeightLimited
import app.shiori.overlay.LineTranslation
import app.shiori.overlay.placePopup
import app.shiori.overlay.popupHeightCap
import app.shiori.ui.Sumi
import app.shiori.ui.SumiPalette
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.ByteArrayInputStream
import java.util.concurrent.Executors
import java.util.zip.ZipFile

/**
 * The EPUB reader: a WebView running assets/reader (our own HTML/CSS/JS) over the book, which is served straight from
 * the EPUB zip. Nothing else loads: every other URL is refused, so a book cannot reach the network.
 *
 * Tapping a word looks it up with the same dictionary, popup and Anki export as the game overlay; the popup also
 * translates the sentence the word is in (the unit of translation for running text, see [Sentences]).
 */
class ReaderActivity : Activity() {
    private val container by lazy { application.container }
    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    /** Library writes are serialized so progress saves land in order. */
    private val io = Executors.newSingleThreadExecutor()

    private lateinit var record: BookRecord
    private lateinit var book: EpubBook
    private lateinit var zip: ZipFile
    private lateinit var web: WebView
    private lateinit var popupHost: FrameLayout

    private var popup: EntryPopup? = null
    private var pal: SumiPalette = Sumi.DARK
    /** Whatever card popupHost shows (dictionary popup or note), for hit-testing; null when none. */
    private var card: View? = null
    private var cardKind = CardKind.Popup
    private val swallow = TouchSwallow()
    private var tapSeq = 0
    @Volatile private var barsShown = false
    @Volatile private var picking = false
    private var vertical = true
    @Volatile private var targetCache: AnkiTarget? = null

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val id = intent.getStringExtra(EXTRA_BOOK_ID)
        val found = id?.let { container.library.book(it) }
        if (found == null) { finish(); return }
        record = found
        try {
            zip = ZipFile(container.library.epub(record.id))
            book = Epub.read(zip)
        } catch (e: Exception) {
            Log.e(TAG, "cannot open book", e)
            finish()
            return
        }
        io.execute { container.library.markOpened(record.id) }
        vertical = readerSettings().let { (it["vertical"] as? JsonPrimitive)?.content != "false" }

        pal = palFor(readerSettings()["theme"]?.let { (it as? JsonPrimitive)?.content })
        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(pal.surface))
        web = WebView(this).apply {
            setBackgroundColor(pal.surface)
            settings.javaScriptEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.domStorageEnabled = false
            settings.setSupportZoom(false)
            settings.textZoom = 100
            isFocusable = true
            // Pick mode is the page's own: no native selection, handles or toolbar. The long press only reaches the page.
            isLongClickable = true
            setOnLongClickListener { true }
            isHapticFeedbackEnabled = true
            webViewClient = Client()
            addJavascriptInterface(Bridge(), "ShioriBridge")
        }
        popupHost = object : FrameLayout(this) {
            // A touch outside the card closes it and is not passed on, like the game overlay. The whole gesture is
            // swallowed (not just the DOWN), or the page would get the UP/MOVE of a touch it never saw start.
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
        setContentView(FrameLayout(this).apply {
            addView(web, FrameLayout.LayoutParams(-1, -1))
            addView(popupHost, FrameLayout.LayoutParams(-1, -1))
        })
        immersive()
        applySystemBarIcons()
        web.loadUrl("$ASSETS_ORIGIN/reader/reader.html")
    }

    override fun onPause() {
        // A page about to be auto-bookmarked is saved now (no JavaScript round trip: the activity may be gone by then).
        pending.take()?.let { save(it) }
        super.onPause()
    }

    override fun onDestroy() {
        scope.cancel()
        io.shutdown()
        if (::web.isInitialized) web.destroy()
        if (::zip.isInitialized) try { zip.close() } catch (_: Exception) {}
        super.onDestroy()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) immersive()
    }

    /** Whether the phone is in dark mode. A change recreates the activity (uiMode is not in configChanges), which re-inits the page. */
    private fun systemDark() =
        (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    /** Reader theme to palette: the page's own Dark/Light setting, or (System, the default) the phone's mode. */
    private fun palFor(theme: String?) = when (theme) {
        "light" -> Sumi.LIGHT
        "dark" -> Sumi.DARK
        else -> if (systemDark()) Sumi.DARK else Sumi.LIGHT
    }

    /** Dark icons on a light page, light icons on a dark one. */
    private fun applySystemBarIcons() {
        val light = pal === Sumi.LIGHT
        val mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
        window.insetsController?.setSystemBarsAppearance(if (light) mask else 0, mask)
    }

    /** The page's theme changed: window, WebView background, bar icons and later popups follow. */
    private fun applyTheme(theme: String?) {
        val next = palFor(theme)
        if (next === pal) return
        pal = next
        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(pal.surface))
        web.setBackgroundColor(pal.surface)
        applySystemBarIcons()
    }

    private fun immersive() {
        window.insetsController?.let {
            it.hide(WindowInsets.Type.systemBars())
            it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    // ── keys ────────────────────────────────────────────────────────────────

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action != KeyEvent.ACTION_DOWN) return super.dispatchKeyEvent(event)
        val k = event.keyCode
        if (card != null && (k == KeyEvent.KEYCODE_BACK || k == KeyEvent.KEYCODE_BUTTON_B)) { closePopup(); return true }
        if (picking && (k == KeyEvent.KEYCODE_BACK || k == KeyEvent.KEYCODE_BUTTON_B)) { js("Reader.back()"); return true }
        popup?.let { p -> if (p.onKey(k)) return true }
        if (k == KeyEvent.KEYCODE_BUTTON_Y || k == KeyEvent.KEYCODE_MENU) { js("Reader.toggleBars()"); return true }
        // With the bars open the D-pad moves between their buttons inside the page.
        if (barsShown) {
            // Closes the settings or contents sheet first, then the bars.
            if (k == KeyEvent.KEYCODE_BACK || k == KeyEvent.KEYCODE_BUTTON_B) { js("Reader.back()"); return true }
            return super.dispatchKeyEvent(event)
        }
        val forward = when (k) {
            KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_BUTTON_R1, KeyEvent.KEYCODE_PAGE_DOWN, KeyEvent.KEYCODE_DPAD_DOWN -> true
            KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_BUTTON_L1, KeyEvent.KEYCODE_PAGE_UP, KeyEvent.KEYCODE_DPAD_UP -> false
            // Vertical text reads right to left, so left is forward.
            KeyEvent.KEYCODE_DPAD_LEFT -> vertical
            KeyEvent.KEYCODE_DPAD_RIGHT -> !vertical
            KeyEvent.KEYCODE_BUTTON_B -> { finish(); return true }
            else -> return super.dispatchKeyEvent(event)
        }
        js(if (forward) "Reader.next()" else "Reader.prev()")
        return true
    }

    // Predictive back (targetSdk 36): the back gesture sends neither onBackPressed nor KEYCODE_BACK. While a card, pick
    // mode, a sheet or the bars are open a callback takes the gesture and closes them; otherwise it is unregistered and
    // the system finishes the reader with its normal animation.
    private val backCallback = OnBackInvokedCallback { if (card != null) closePopup() else js("Reader.back()") }
    private var backRegistered = false

    private fun updateBackCallback() {
        val want = card != null || picking || barsShown
        if (want == backRegistered) return
        backRegistered = want
        if (want) onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, backCallback)
        else onBackInvokedDispatcher.unregisterOnBackInvokedCallback(backCallback)
    }

    // ── page ↔ app ──────────────────────────────────────────────────────────

    private fun js(code: String) = main.post { if (!isDestroyed) web.evaluateJavascript(code, null) }

    private fun readerSettings(): JsonObject = try {
        container.prefs.getString(AppPrefs.READER_SETTINGS, null)?.let { kotlinx.serialization.json.Json.parseToJsonElement(it) as? JsonObject }
    } catch (e: Exception) { null } ?: JsonObject(emptyMap())

    private fun initConfig(): String = buildJsonObject {
        put("base", "$BOOK_ORIGIN/")
        put("title", record.title)
        put("spine", JsonArray(book.spine.map { JsonPrimitive(it.href) }))
        put("styles", JsonArray(book.stylesheets.map { JsonPrimitive(it) }))
        put("toc", JsonArray(book.toc.map { t ->
            buildJsonObject {
                put("title", t.title); put("spineIndex", t.spineIndex); put("depth", t.depth)
                t.fragment?.let { put("fragment", it) }
            }
        }))
        put("chapter", record.position.chapter.coerceIn(0, book.spine.size - 1))
        put("offset", record.position.offset)
        put("settings", JsonObject(mapOf("vertical" to JsonPrimitive(true)) + readerSettings()))
        put("systemDark", systemDark())
    }.toString()

    /** The place auto bookmark would save once the reader stops moving; saved when the reader leaves. */
    private val pending = PendingPlace()

    private fun save(p: ReadingPosition) = io.execute { container.library.savePosition(record.id, p) }

    @Suppress("unused") // Called from JavaScript on a WebView thread.
    private inner class Bridge {
        @JavascriptInterface fun ready() = js("Reader.init(${initConfig()})")

        @JavascriptInterface fun tap(text: String, index: Int, before: String, left: Float, top: Float, right: Float, bottom: Float) =
            main.post { onTap(text, index, before, RectF(left, top, right, bottom)) }

        /** The bookmark (where the book reopens), set by the 栞 button or by auto bookmark. */
        @JavascriptInterface fun progress(chapter: Int, offset: Int, fraction: Double) {
            pending.clear()
            save(ReadingPosition(chapter, offset, fraction.coerceIn(0.0, 1.0)))
        }

        /** The place auto bookmark would save; a negative chapter means none (auto bookmark off, or just saved). */
        @JavascriptInterface fun pending(chapter: Int, offset: Int, fraction: Double) = pending.set(chapter, offset, fraction)

        @JavascriptInterface fun saveSettings(json: String) {
            container.prefs.edit().putString(AppPrefs.READER_SETTINGS, json).apply()
            vertical = !json.contains("\"vertical\":false")
            val theme = try { ((kotlinx.serialization.json.Json.parseToJsonElement(json) as? JsonObject)?.get("theme") as? JsonPrimitive)?.content } catch (e: Exception) { null }
            main.post { if (!isDestroyed) applyTheme(theme) }
        }

        @JavascriptInterface fun bars(shown: Boolean) { barsShown = shown; main.post { if (!isDestroyed) updateBackCallback() } }

        /** Pick mode started or ended; Back ends it first. */
        @JavascriptInterface fun picking(on: Boolean) { picking = on; main.post { if (!isDestroyed) updateBackCallback() } }

        /** A short tick when pick mode starts. */
        @JavascriptInterface fun haptic() { main.post { if (!isDestroyed) web.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS) } }

        /** Translate in the pick bar: the phone's own translator gets the picked text. */
        @JavascriptInterface fun translateWith(text: String) { main.post { if (!isDestroyed) this@ReaderActivity.translateWith(text) } }

        /** Copy in the pick bar. */
        @JavascriptInterface fun copyText(text: String) { main.post { if (!isDestroyed) copyToClipboard(this@ReaderActivity, text) } }

        @JavascriptInterface fun close() = main.post { finish() }
    }

    // ── lookup popup ────────────────────────────────────────────────────────

    /** [cssRect] is the tapped character in CSS pixels of the page. */
    private fun onTap(paragraph: String, index: Int, before: String, cssRect: RectF) {
        closePopup()
        val seq = ++tapSeq
        scope.launch(Dispatchers.Default) {
            val results = try { container.lookup.at(paragraph, index) } catch (e: Exception) { Log.e(TAG, "lookup failed", e); emptyList() }
            // Nothing found: say why, once per tap and off the main thread (the dictionary list is a database read).
            val note = if (results.isNotEmpty()) null else {
                val none = try { container.dictionaryDb.dictionaries().isEmpty() } catch (e: Exception) { false }
                if (none) NO_DICTIONARY_MESSAGE else noMatchMessage(paragraph, index)
            }
            main.post {
                if (seq != tapSeq || isDestroyed) return@post
                if (results.isNotEmpty()) showPopup(paragraph, index, before, cssRect, results)
                else if (note != null) showNote(note, cssRect)
            }
        }
    }

    private fun showPopup(paragraph: String, index: Int, before: String, cssRect: RectF, results: List<LookupResult>) {
        val d = resources.displayMetrics.density
        val word = Box(cssRect.left * d, cssRect.top * d, cssRect.right * d, cssRect.bottom * d)
        // The card shows the sentence, not the whole paragraph; the match index moves with it.
        val range = Sentences.rangeAround(paragraph, index)
        val sentence = if (range.isEmpty()) paragraph else paragraph.substring(range.first, range.last + 1)
        val sentenceStart = if (range.isEmpty()) 0 else range.first

        lateinit var p: EntryPopup
        p = EntryPopup(this, results, AddState.CHECKING, onAdd = { r -> add(p, sentence, index - sentenceStart, r) }, pal = pal)
        p.onClose = { closePopup() }
        p.onIndexChanged = { r ->
            js("Reader.highlight(${r.matched.length})")
            p.setAddState(AddState.CHECKING)
            check(p, r)
        }
        popup = p
        attachCard(p.view, CardKind.Popup, word) { popup === p }
        js("Reader.highlight(${results[0].matched.length})")
        check(p, results[0])
        translate(p, sentence.trim(), ReaderContext.forSentence(before, paragraph, sentenceStart))
    }

    /** Puts [v] in popupHost next to [word] (frame px) and keeps it placed while [current] holds. */
    private fun attachCard(v: View, kind: CardKind, word: Box, current: () -> Boolean) {
        card = v
        updateBackCallback()
        cardKind = kind
        // A tall entry scrolls inside the room above or below the word instead of covering it; the cap depends on the word
        // alone, so the card's own height cannot make it flip (and it is set before the first measure, outside a layout pass).
        (v as? HeightLimited)?.limitHeight(
            if (web.height > 0) popupHeightCap(web.height, word, minBand = (MIN_CARD_BAND_DP * resources.displayMetrics.density).toInt()) else null,
        )
        popupHost.removeAllViews()
        popupHost.addView(v, FrameLayout.LayoutParams(-2, -2))
        popupHost.visibility = View.VISIBLE
        v.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            if (current()) {
                val pos = placePopup(popupHost.width, popupHost.height, word, v.width, v.height)
                v.translationX = pos.left.toFloat()
                v.translationY = pos.top.toFloat()
            }
        }
    }

    private fun cssBox(r: RectF): Box {
        val d = resources.displayMetrics.density
        return Box(r.left * d, r.top * d, r.right * d, r.bottom * d)
    }

    /** A transient message card near [cssRect]; any tap closes it (and still reaches the page), and it goes by itself after about 2 s. */
    private fun showNote(message: String, cssRect: RectF) {
        val v = ReaderCard.note(this, pal, message).view
        attachCard(v, CardKind.Note, cssBox(cssRect)) { card === v }
        main.postDelayed({ if (card === v && !isDestroyed) closePopup() }, NOTE_MS)
    }

    /** Opens the phone's translator on [text]; a note when there is none. Pick mode stays on. */
    private fun translateWith(text: String) {
        if (text.isBlank()) return
        if (openTranslator(this, text) == TranslatorLaunch.NoTranslator) {
            val d = resources.displayMetrics.density
            val cx = web.width / d / 2
            val cy = web.height / d / 2
            showNote(NO_TRANSLATOR_MESSAGE, RectF(cx - 1, cy - 1, cx + 1, cy + 1))
        }
    }

    private fun closePopup() {
        if (popup == null && card == null) return
        tapSeq++
        popup = null
        card = null
        updateBackCallback()
        popupHost.removeAllViews()
        // Stay in place until the gesture that closed the card ends, or popupHost would lose its remaining events.
        if (!swallow.active) popupHost.visibility = View.GONE
        js("Reader.clearHighlight()")
    }

    private fun translate(p: EntryPopup, sentence: String, context: String) {
        if (!container.translation.settings.showInPopup || sentence.isEmpty()) return
        scope.launch(Dispatchers.IO) {
            if (!container.translation.canTranslate()) return@launch
            main.post { if (popup === p) p.setTranslation(LineTranslation.Pending) }
            val shown = try {
                LineTranslation.Done(container.translation.translateInBook(sentence, context).text)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "translation failed", e)
                LineTranslation.Failed("Translation unavailable")
            }
            main.post { if (popup === p) p.setTranslation(shown) }
        }
    }

    private fun target(): AnkiTarget = targetCache ?: container.exporter.target().also { targetCache = it }

    private fun check(p: EntryPopup, r: LookupResult) {
        scope.launch(Dispatchers.IO) {
            val (state, label) = when (val t = target()) {
                is AnkiTarget.Unavailable -> AddState.UNAVAILABLE to t.label
                is AnkiTarget.Ok -> (if (container.exporter.isDuplicate(t, r.entry.expression)) AddState.DUPLICATE else AddState.READY) to null
            }
            main.post { if (popup === p && p.current() === r) p.setAddState(state, label) }
        }
    }

    /** The card's picture is the page as it looks now, popup excluded. */
    private fun add(p: EntryPopup, sentence: String, matchStart: Int, r: LookupResult) {
        val shot = Bitmap.createBitmap(web.width.coerceAtLeast(1), web.height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        web.draw(Canvas(shot).apply { drawColor(pal.surface) })
        scope.launch(Dispatchers.IO) {
            val id = when (val t = target()) {
                is AnkiTarget.Unavailable -> null
                is AnkiTarget.Ok -> container.exporter.add(t, CardInput(r, sentence, matchStart.coerceAtLeast(0), ""), shot)
            }
            if (id == null) targetCache = null
            shot.recycle()
            main.post {
                if (popup !== p || p.current() !== r) return@post
                if (id != null) p.setAddState(AddState.ADDED) else p.setAddState(AddState.UNAVAILABLE, "Add failed")
            }
        }
    }

    // ── serving ─────────────────────────────────────────────────────────────

    private inner class Client : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true // never navigate

        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse {
            val url = request.url
            return try {
                when ("${url.scheme}://${url.host}") {
                    ASSETS_ORIGIN -> {
                        val path = url.path.orEmpty().trimStart('/')
                        val font = FONTS[path.removePrefix("res/font/")].takeIf { path.startsWith("res/font/") }
                        if (font != null) WebResourceResponse("font/ttf", null, resources.openRawResource(font))
                        else if (!path.startsWith("reader/") || path.contains("..")) notFound()
                        else WebResourceResponse(mimeOf(path), "utf-8", assets.open(path))
                    }
                    BOOK_ORIGIN -> {
                        val path = url.path.orEmpty().trimStart('/')
                        val entry = zip.getEntry(path) ?: return notFound()
                        WebResourceResponse(
                            mimeOf(path), if (isText(path)) "utf-8" else null, 200, "OK",
                            bookHeaders(), zip.getInputStream(entry),
                        )
                    }
                    else -> notFound()
                }
            } catch (e: Exception) {
                notFound()
            }
        }

        private fun notFound() = WebResourceResponse("text/plain", "utf-8", 404, "Not Found", emptyMap(), ByteArrayInputStream(ByteArray(0)))
    }

    companion object {
        private const val TAG = "ShioriReader"
        const val EXTRA_BOOK_ID = "book_id"
        private const val ASSETS_ORIGIN = "https://appassets.shiori"
        private const val BOOK_ORIGIN = "https://book.shiori"
        private const val NOTE_MS = 2000L

        /** Least free height above or below the tapped word worth shrinking a dictionary card into; otherwise it sits beside the word. */
        private const val MIN_CARD_BAND_DP = 200

        /** The app's font, for the reader's bars and sheets (reader.css declares them with @font-face). */
        private val FONTS = mapOf(
            "ibm_plex_sans_jp_regular.ttf" to R.font.ibm_plex_sans_jp_regular,
            "ibm_plex_sans_jp_medium.ttf" to R.font.ibm_plex_sans_jp_medium,
        )

        /** The reader page and the book are different origins, so its fetch() calls need CORS. */
        internal fun bookHeaders(): Map<String, String> = mapOf("Access-Control-Allow-Origin" to ASSETS_ORIGIN)

        fun open(context: Context, id: String) =
            context.startActivity(Intent(context, ReaderActivity::class.java).putExtra(EXTRA_BOOK_ID, id))

        fun mimeOf(path: String): String = when (path.substringAfterLast('.', "").lowercase()) {
            "xhtml", "xht" -> "application/xhtml+xml"
            "html", "htm" -> "text/html"
            "css" -> "text/css"
            "js" -> "application/javascript"
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "gif" -> "image/gif"
            "webp" -> "image/webp"
            "svg" -> "image/svg+xml"
            "otf" -> "font/otf"
            "ttf" -> "font/ttf"
            "woff" -> "font/woff"
            "woff2" -> "font/woff2"
            else -> "application/octet-stream"
        }

        private fun isText(path: String) = mimeOf(path).let { it.startsWith("text/") || it.contains("xml") || it.contains("javascript") }

    }
}

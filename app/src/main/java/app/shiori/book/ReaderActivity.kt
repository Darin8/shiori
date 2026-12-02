package app.shiori.book

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.RectF
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.ActionMode
import android.view.KeyEvent
import android.view.Menu
import android.view.MenuItem
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import app.shiori.ShioriApp
import app.shiori.anki.AnkiTarget
import app.shiori.anki.CardInput
import app.shiori.dict.LookupResult
import app.shiori.layout.Sentences
import app.shiori.overlay.AddState
import app.shiori.overlay.Box
import app.shiori.overlay.EntryPopup
import app.shiori.overlay.LineTranslation
import app.shiori.overlay.placePopup
import app.shiori.ui.Sumi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.floatOrNull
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
    private val app get() = application as ShioriApp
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
    /** Whatever card popupHost shows (dictionary popup, note or translation card), for hit-testing; null when none. */
    private var card: View? = null
    private var cardKind = CardKind.Popup
    private val swallow = TouchSwallow()
    private var tapSeq = 0
    private var barsShown = false
    private var vertical = true
    @Volatile private var targetCache: AnkiTarget? = null

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val id = intent.getStringExtra(EXTRA_BOOK_ID)
        val found = id?.let { app.library.book(it) }
        if (found == null) { finish(); return }
        record = found
        try {
            zip = ZipFile(app.library.epub(record.id))
            book = Epub.read(zip)
        } catch (e: Exception) {
            Log.e(TAG, "cannot open book", e)
            finish()
            return
        }
        io.execute { app.library.markOpened(record.id) }
        vertical = readerSettings().let { (it["vertical"] as? JsonPrimitive)?.content != "false" }

        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Sumi.INK))
        web = ReaderWebView(this) { mode -> translateSelection(mode) }.apply {
            setBackgroundColor(Sumi.INK)
            settings.javaScriptEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.domStorageEnabled = false
            settings.setSupportZoom(false)
            settings.textZoom = 100
            isFocusable = true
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

    // ── page ↔ app ──────────────────────────────────────────────────────────

    private fun js(code: String) = main.post { if (!isDestroyed) web.evaluateJavascript(code, null) }

    private fun readerSettings(): JsonObject = try {
        app.prefs.getString(PREF_SETTINGS, null)?.let { kotlinx.serialization.json.Json.parseToJsonElement(it) as? JsonObject }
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
    }.toString()

    /** The place auto bookmark would save once the reader stops moving; saved when the reader leaves. */
    private val pending = PendingPlace()

    private fun save(p: ReadingPosition) = io.execute { app.library.savePosition(record.id, p) }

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
            app.prefs.edit().putString(PREF_SETTINGS, json).apply()
            vertical = !json.contains("\"vertical\":false")
        }

        @JavascriptInterface fun bars(shown: Boolean) { barsShown = shown }

        @JavascriptInterface fun close() = main.post { finish() }
    }

    // ── lookup popup ────────────────────────────────────────────────────────

    /** [cssRect] is the tapped character in CSS pixels of the page. */
    private fun onTap(paragraph: String, index: Int, before: String, cssRect: RectF) {
        closePopup()
        val seq = ++tapSeq
        scope.launch(Dispatchers.Default) {
            val results = try { app.lookup.at(paragraph, index) } catch (e: Exception) { Log.e(TAG, "lookup failed", e); emptyList() }
            // Nothing found: say why, once per tap and off the main thread (the dictionary list is a database read).
            val note = if (results.isNotEmpty()) null else {
                val none = try { app.dictionaryDb.dictionaries().isEmpty() } catch (e: Exception) { false }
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
        p = EntryPopup(this, results, AddState.CHECKING, onAdd = { r -> add(p, sentence, index - sentenceStart, r) })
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
        cardKind = kind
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
        val v = ReaderCard.note(this, message).view
        attachCard(v, CardKind.Note, cssBox(cssRect)) { card === v }
        main.postDelayed({ if (card === v && !isDestroyed) closePopup() }, NOTE_MS)
    }

    private var translateSeq = 0

    /** Asks the page for the selection (text without furigana and its box), then shows its translation. */
    private fun translateSelection(mode: ActionMode) {
        web.evaluateJavascript("Reader.selectionInfo()") { raw ->
            mode.finish()
            js("Reader.clearSelection()")
            val info = try {
                Json.parseToJsonElement(Json.parseToJsonElement(raw).jsonPrimitive.content) as JsonObject
            } catch (e: Exception) { return@evaluateJavascript }
            val text = (info["text"] as? JsonPrimitive)?.content.orEmpty()
            if (text.isEmpty() || isDestroyed) return@evaluateJavascript
            fun f(k: String) = (info[k] as? JsonPrimitive)?.floatOrNull ?: 0f
            val before = (info["before"] as? JsonPrimitive)?.content.orEmpty()
            showTranslationCard(text, ReaderContext.forSelection(before), RectF(f("left"), f("top"), f("right"), f("bottom")))
        }
    }

    private fun showTranslationCard(text: String, context: String, cssRect: RectF) {
        closePopup()
        val seq = ++translateSeq
        scope.launch(Dispatchers.IO) {
            val can = app.translationAvailable() // a selection is translated on request, whatever the popup switch says
            main.post {
                if (seq != translateSeq || isDestroyed) return@post
                val c = TranslationCard(this@ReaderActivity, text, noModel = !can)
                val v = c.view
                attachCard(v, CardKind.Translation, cssBox(cssRect)) { card === v }
                if (!can) return@post
                scope.launch(Dispatchers.IO) {
                    val shown = try {
                        LineTranslation.Done(app.translateInBook(text, context).text)
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.w(TAG, "selection translation failed", e)
                        LineTranslation.Failed("Translation unavailable")
                    }
                    main.post { if (card === v) c.set(shown) }
                }
            }
        }
    }

    private fun closePopup() {
        if (popup == null && card == null) return
        tapSeq++
        translateSeq++
        popup = null
        card = null
        popupHost.removeAllViews()
        // Stay in place until the gesture that closed the card ends, or popupHost would lose its remaining events.
        if (!swallow.active) popupHost.visibility = View.GONE
        js("Reader.clearHighlight()")
    }

    private fun translate(p: EntryPopup, sentence: String, context: String) {
        if (!app.translationSettings.showInPopup || sentence.isEmpty()) return
        scope.launch(Dispatchers.IO) {
            if (!app.canTranslate()) return@launch
            main.post { if (popup === p) p.setTranslation(LineTranslation.Pending) }
            val shown = try {
                LineTranslation.Done(app.translateInBook(sentence, context).text)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "translation failed", e)
                LineTranslation.Failed("Translation unavailable")
            }
            main.post { if (popup === p) p.setTranslation(shown) }
        }
    }

    private fun target(): AnkiTarget = targetCache ?: app.exporter.target().also { targetCache = it }

    private fun check(p: EntryPopup, r: LookupResult) {
        scope.launch(Dispatchers.IO) {
            val (state, label) = when (val t = target()) {
                is AnkiTarget.Unavailable -> AddState.UNAVAILABLE to t.label
                is AnkiTarget.Ok -> (if (app.exporter.isDuplicate(t, r.entry.expression)) AddState.DUPLICATE else AddState.READY) to null
            }
            main.post { if (popup === p && p.current() === r) p.setAddState(state, label) }
        }
    }

    /** The card's picture is the page as it looks now, popup excluded. */
    private fun add(p: EntryPopup, sentence: String, matchStart: Int, r: LookupResult) {
        val shot = Bitmap.createBitmap(web.width.coerceAtLeast(1), web.height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        web.draw(Canvas(shot).apply { drawColor(Sumi.INK) })
        scope.launch(Dispatchers.IO) {
            val id = when (val t = target()) {
                is AnkiTarget.Unavailable -> null
                is AnkiTarget.Ok -> app.exporter.add(t, CardInput(r, sentence, matchStart.coerceAtLeast(0), ""), shot)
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
                        if (!path.startsWith("reader/") || path.contains("..")) notFound()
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
        const val PREF_SETTINGS = "reader.settings"
        private const val ASSETS_ORIGIN = "https://appassets.shiori"
        private const val BOOK_ORIGIN = "https://book.shiori"
        private const val NOTE_MS = 2000L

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

/**
 * The reader's WebView. Its floating text-selection toolbar gets a "Translate" action first and loses Share and Web
 * search (the rest, Copy and so on, stays as the system offers it).
 */
private class ReaderWebView(context: Context, private val onTranslate: (ActionMode) -> Unit) : WebView(context) {
    override fun startActionMode(callback: ActionMode.Callback?, type: Int): ActionMode? =
        if (callback != null && type == ActionMode.TYPE_FLOATING) super.startActionMode(Wrapped(callback), type)
        else super.startActionMode(callback, type)

    private inner class Wrapped(private val inner: ActionMode.Callback) : ActionMode.Callback2() {
        override fun onCreateActionMode(mode: ActionMode, menu: Menu): Boolean =
            inner.onCreateActionMode(mode, menu).also { customize(menu) }

        override fun onPrepareActionMode(mode: ActionMode, menu: Menu): Boolean =
            inner.onPrepareActionMode(mode, menu).also { customize(menu) }

        override fun onActionItemClicked(mode: ActionMode, item: MenuItem): Boolean {
            if (item.itemId == ID_TRANSLATE) { onTranslate(mode); return true }
            return inner.onActionItemClicked(mode, item)
        }

        override fun onDestroyActionMode(mode: ActionMode) = inner.onDestroyActionMode(mode)

        override fun onGetContentRect(mode: ActionMode, view: View, outRect: android.graphics.Rect) {
            if (inner is ActionMode.Callback2) inner.onGetContentRect(mode, view, outRect)
            else super.onGetContentRect(mode, view, outRect)
        }

        /** Idempotent: the system may rebuild the menu on every prepare. */
        private fun customize(menu: Menu) {
            val doomed = (0 until menu.size()).map { menu.getItem(it) }.filter { item ->
                val title = item.title?.toString().orEmpty().lowercase()
                item.itemId == android.R.id.shareText || title == "share" || title == "web search"
            }
            // removeItem works by id: only take an item out when no other item shares its id.
            for (item in doomed) {
                if ((0 until menu.size()).count { menu.getItem(it).itemId == item.itemId } == 1) menu.removeItem(item.itemId)
            }
            if (menu.findItem(ID_TRANSLATE) == null) {
                val order = translateOrder((0 until menu.size()).map { menu.getItem(it).order })
                menu.add(Menu.NONE, ID_TRANSLATE, order, "Translate").setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
            }
        }
    }

    private companion object {
        const val ID_TRANSLATE = 0x7452
    }
}

/** Menu order for "Translate": just before the first existing item, never negative (a negative order crashes MenuBuilder). */
internal fun translateOrder(existing: List<Int>): Int = maxOf(0, (existing.filter { it >= 0 }.minOrNull() ?: 0) - 1)

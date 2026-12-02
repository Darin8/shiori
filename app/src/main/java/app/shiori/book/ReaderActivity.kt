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
import android.view.KeyEvent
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
        web = WebView(this).apply {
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
            // A touch outside the popup closes it and is not passed on, like the game overlay.
            override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
                val p = popup?.view ?: return false
                if (ev.actionMasked != MotionEvent.ACTION_DOWN) return false
                // The card is placed with translation, so test against x/y (which include it), not left/top.
                val inside = ev.x >= p.x && ev.x <= p.x + p.width && ev.y >= p.y && ev.y <= p.y + p.height
                if (!inside) closePopup()
                return !inside
            }
            override fun onTouchEvent(event: MotionEvent) = popup != null
        }.apply { visibility = View.GONE }
        setContentView(FrameLayout(this).apply {
            addView(web, FrameLayout.LayoutParams(-1, -1))
            addView(popupHost, FrameLayout.LayoutParams(-1, -1))
        })
        immersive()
        web.loadUrl("$ASSETS_ORIGIN/reader/reader.html")
    }

    override fun onPause() {
        // A page about to be auto-bookmarked is saved now rather than lost.
        if (::web.isInitialized) web.evaluateJavascript("Reader.flushAutoBookmark && Reader.flushAutoBookmark()", null)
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
        popup?.let { p ->
            if (k == KeyEvent.KEYCODE_BACK || k == KeyEvent.KEYCODE_BUTTON_B) { closePopup(); return true }
            if (p.onKey(k)) return true
        }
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

    @Suppress("unused") // Called from JavaScript on a WebView thread.
    private inner class Bridge {
        @JavascriptInterface fun ready() = js("Reader.init(${initConfig()})")

        @JavascriptInterface fun tap(text: String, index: Int, left: Float, top: Float, right: Float, bottom: Float) =
            main.post { onTap(text, index, RectF(left, top, right, bottom)) }

        /** The bookmark (where the book reopens), set by the 栞 button or by auto bookmark. */
        @JavascriptInterface fun progress(chapter: Int, offset: Int, fraction: Double) {
            io.execute { app.library.savePosition(record.id, ReadingPosition(chapter, offset, fraction.coerceIn(0.0, 1.0))) }
        }

        @JavascriptInterface fun saveSettings(json: String) {
            app.prefs.edit().putString(PREF_SETTINGS, json).apply()
            vertical = !json.contains("\"vertical\":false")
        }

        @JavascriptInterface fun bars(shown: Boolean) { barsShown = shown }

        @JavascriptInterface fun close() = main.post { finish() }
    }

    // ── lookup popup ────────────────────────────────────────────────────────

    /** [cssRect] is the tapped character in CSS pixels of the page. */
    private fun onTap(paragraph: String, index: Int, cssRect: RectF) {
        closePopup()
        val seq = ++tapSeq
        scope.launch(Dispatchers.Default) {
            val results = try { app.lookup.at(paragraph, index) } catch (e: Exception) { Log.e(TAG, "lookup failed", e); emptyList() }
            main.post {
                if (seq != tapSeq || isDestroyed) return@post
                if (results.isNotEmpty()) showPopup(paragraph, index, cssRect, results)
            }
        }
    }

    private fun showPopup(paragraph: String, index: Int, cssRect: RectF, results: List<LookupResult>) {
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
        popupHost.removeAllViews()
        popupHost.addView(p.view, FrameLayout.LayoutParams(-2, -2))
        popupHost.visibility = View.VISIBLE
        fun place() {
            val pos = placePopup(popupHost.width, popupHost.height, word, p.view.width, p.view.height)
            p.view.translationX = pos.left.toFloat()
            p.view.translationY = pos.top.toFloat()
        }
        p.view.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> if (popup === p) place() }
        js("Reader.highlight(${results[0].matched.length})")
        check(p, results[0])
        translate(p, sentence.trim())
    }

    private fun closePopup() {
        if (popup == null) return
        tapSeq++
        popup = null
        popupHost.removeAllViews()
        popupHost.visibility = View.GONE
        js("Reader.clearHighlight()")
    }

    private fun translate(p: EntryPopup, sentence: String) {
        if (!app.translationSettings.showInPopup || sentence.isEmpty()) return
        scope.launch(Dispatchers.IO) {
            if (!app.canTranslate()) return@launch
            main.post { if (popup === p) p.setTranslation(LineTranslation.Pending) }
            val shown = try {
                LineTranslation.Done(app.translateText(sentence).text)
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

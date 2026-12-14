package app.shiori.book

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.RectF
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.webkit.WebView
import android.widget.FrameLayout
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import app.shiori.grammar.GrammarActivity
import app.shiori.LOG_TAG
import app.shiori.anki.AnkiAddFlow
import app.shiori.container
import app.shiori.layout.Sentences
import app.shiori.prefs.AppPrefs
import app.shiori.ui.Sumi
import app.shiori.ui.SumiPalette
import java.util.concurrent.Executors
import java.util.zip.ZipFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * The EPUB reader: a WebView running assets/reader over the book, served straight from the EPUB zip. Every other URL
 * is refused, so a book cannot reach the network. A tapped word opens the same lookup popup and Anki export as the
 * game overlay.
 */
class ReaderActivity : Activity() {
    private val container by lazy { application.container }
    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    /** Library writes are serialized so progress saves land in order. */
    private val io = Executors.newSingleThreadExecutor()

    private val root by lazy { FrameLayout(this) }

    private lateinit var record: BookRecord
    private lateinit var book: EpubBook
    @Volatile private lateinit var zip: ZipFile
    private lateinit var web: WebView
    private lateinit var popups: ReaderPopupController

    private var pal: SumiPalette = Sumi.DARK
    private val pending = PendingPlace()
    @Volatile private var barsShown = false
    @Volatile private var picking = false
    private var vertical = true

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val id = intent.getStringExtra(EXTRA_BOOK_ID)
        if (id == null) { finish(); return }
        vertical = readerSettings().let { (it["vertical"] as? JsonPrimitive)?.content != "false" }
        pal = palFor(readerSettings().theme())
        // The themed window shows while the book opens; the page then paints its own "Loading…".
        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(pal.surface))
        setContentView(root)
        immersive()
        applySystemBarIcons()
        scope.launch { openBook(id) }
    }

    /** Opens the EPUB off the main thread, then builds the page; finishes when it can't be opened. */
    private suspend fun openBook(id: String) {
        val opened = try {
            withContext(Dispatchers.IO) {
                val found = container.library.book(id) ?: return@withContext null
                val file = ZipFile(container.library.epub(found.id))
                try {
                    val parsed = Epub.read(file)
                    zip = file // onDestroy closes it from here on
                    if (isDestroyed) file.close()
                    found to parsed
                } catch (e: Exception) {
                    file.close()
                    throw e
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(LOG_TAG, "cannot open book", e)
            finish()
            return
        }
        if (opened == null) { finish(); return }
        record = opened.first
        book = opened.second
        io.execute { container.library.markOpened(record.id) }
        showReader()
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun showReader() {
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
            webViewClient = ReaderServer(resources, assets, zip)
            addJavascriptInterface(ReaderBridge(bridgeHost, pending, main), "ShioriBridge")
        }
        popups = ReaderPopupController(
            activity = this, web = web,
            lookup = container.lookup, dictionaryDb = container.dictionaryDb,
            translation = container.translation, anki = AnkiAddFlow(container.exporter),
            audio = container.wordAudio, known = container.knownWords,
            scope = scope, main = main, palette = { pal }, evaluate = ::js, onCardChanged = ::updateBackCallback,
        )
        root.addView(web, FrameLayout.LayoutParams(-1, -1))
        root.addView(popups.view, FrameLayout.LayoutParams(-1, -1))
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

    /** Whether the phone is in dark mode. uiMode is not in configChanges, so a change recreates the activity. */
    private fun systemDark() =
        (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    private fun palFor(theme: String?) = when (theme) {
        "light" -> Sumi.LIGHT
        "dark" -> Sumi.DARK
        else -> if (systemDark()) Sumi.DARK else Sumi.LIGHT
    }

    private fun applySystemBarIcons() {
        val light = pal === Sumi.LIGHT
        val mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
        window.insetsController?.setSystemBarsAppearance(if (light) mask else 0, mask)
    }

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

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action != KeyEvent.ACTION_DOWN) return super.dispatchKeyEvent(event)
        val k = event.keyCode
        if (!::popups.isInitialized) return super.dispatchKeyEvent(event) // the book is still opening
        if (popups.hasCard && (k == KeyEvent.KEYCODE_BACK || k == KeyEvent.KEYCODE_BUTTON_B)) { popups.closePopup(); return true }
        if (picking && (k == KeyEvent.KEYCODE_BACK || k == KeyEvent.KEYCODE_BUTTON_B)) { js("Reader.back()"); return true }
        if (popups.onKey(k)) return true
        if (k == KeyEvent.KEYCODE_BUTTON_Y || k == KeyEvent.KEYCODE_MENU) { js("Reader.toggleBars()"); return true }
        if (barsShown) {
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

    // Predictive back (targetSdk 36): the gesture sends neither onBackPressed nor KEYCODE_BACK, so while a card, pick
    // mode, a sheet or the bars are open this callback takes it; otherwise it is unregistered.
    private val backCallback = OnBackInvokedCallback { if (popups.hasCard) popups.closePopup() else js("Reader.back()") }
    private var backRegistered = false

    private fun updateBackCallback() {
        val want = popups.hasCard || picking || barsShown
        if (want == backRegistered) return
        backRegistered = want
        if (want) onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, backCallback)
        else onBackInvokedDispatcher.unregisterOnBackInvokedCallback(backCallback)
    }

    private fun js(code: String) = main.post { if (!isDestroyed) web.evaluateJavascript(code, null) }

    private fun readerSettings(): JsonObject = parseReaderSettings(container.prefs.getString(AppPrefs.READER_SETTINGS, null))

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

    private fun save(p: ReadingPosition) = io.execute { container.library.savePosition(record.id, p) }

    private val bridgeHost = object : ReaderBridgeHost {
        override val isGone get() = isDestroyed
        override fun initConfig() = this@ReaderActivity.initConfig()
        override fun evaluate(code: String) { js(code) }
        override fun onTap(paragraph: String, index: Int, before: String, cssRect: RectF) = popups.onTap(paragraph, index, before, cssRect)
        override fun savePosition(p: ReadingPosition) = save(p)
        override fun saveSettings(json: String) {
            container.prefs.edit().putString(AppPrefs.READER_SETTINGS, json).apply()
            vertical = !json.contains("\"vertical\":false")
        }
        override fun applyTheme(theme: String?) = this@ReaderActivity.applyTheme(theme)
        override fun setBarsShown(shown: Boolean) { barsShown = shown }
        override fun setPicking(on: Boolean) { picking = on }
        override fun onBackStateChanged() = updateBackCallback()
        override fun haptic() { web.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS) }
        override fun translateWith(text: String) = this@ReaderActivity.translateWith(text)
        override fun explainGrammar(text: String, before: String) {
            if (text.isNotBlank()) GrammarActivity.open(this@ReaderActivity, text, before.ifBlank { null })
        }
        override fun copyText(text: String) = copyToClipboard(this@ReaderActivity, text)
        override fun close() = finish()
    }

    /** Opens the phone's translator on [text]; a note when there is none. Pick mode stays on. */
    private fun translateWith(text: String) {
        if (text.isBlank()) return
        if (openTranslator(this, text) == TranslatorLaunch.NoTranslator) {
            val d = resources.displayMetrics.density
            val cx = web.width / d / 2
            val cy = web.height / d / 2
            popups.showNote(NO_TRANSLATOR_MESSAGE, RectF(cx - 1, cy - 1, cx + 1, cy + 1))
        }
    }

    companion object {
        const val EXTRA_BOOK_ID = "book_id"

        fun open(context: Context, id: String) =
            context.startActivity(Intent(context, ReaderActivity::class.java).putExtra(EXTRA_BOOK_ID, id))
    }
}

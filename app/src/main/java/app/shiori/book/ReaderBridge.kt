package app.shiori.book

import android.graphics.RectF
import android.os.Handler
import android.webkit.JavascriptInterface

/** What the reader page can ask of the activity. Functions marked "main" are called on the main thread, the rest on a WebView thread. */
internal interface ReaderBridgeHost {
    val isGone: Boolean

    /** The page's start-up JSON: the book's spine, contents, position and settings. */
    fun initConfig(): String
    fun evaluate(code: String)

    /** main: the page reports a tapped character ([cssRect] in CSS pixels). */
    fun onTap(paragraph: String, index: Int, before: String, cssRect: RectF)
    fun savePosition(p: ReadingPosition)
    fun saveSettings(json: String)

    /** main */
    fun applyTheme(theme: String?)
    fun setBarsShown(shown: Boolean)
    fun setPicking(on: Boolean)

    /** main: bars or pick mode changed, so the back gesture's owner may change. */
    fun onBackStateChanged()

    /** main */
    fun haptic()
    fun translateWith(text: String)
    /** Opens the grammar sheet on [text]; [before] is the book text before it. */
    fun explainGrammar(text: String, before: String)
    fun copyText(text: String)
    fun close()
}

/** The `ShioriBridge` object the reader page calls from JavaScript. Everything that touches views is posted to the main thread. */
@Suppress("unused") // Called from JavaScript on a WebView thread.
internal class ReaderBridge(
    private val host: ReaderBridgeHost,
    private val pending: PendingPlace,
    private val main: Handler,
) {
    private fun onMain(block: () -> Unit) { main.post { if (!host.isGone) block() } }

    @JavascriptInterface fun ready() = host.evaluate("Reader.init(${host.initConfig()})")

    @JavascriptInterface fun tap(text: String, index: Int, before: String, left: Float, top: Float, right: Float, bottom: Float) {
        main.post { host.onTap(text, index, before, RectF(left, top, right, bottom)) }
    }

    /** The bookmark (where the book reopens), set by the 栞 button or by auto bookmark. */
    @JavascriptInterface fun progress(chapter: Int, offset: Int, fraction: Double) {
        pending.clear()
        host.savePosition(ReadingPosition(chapter, offset, fraction.coerceIn(0.0, 1.0)))
    }

    /** The place auto bookmark would save; a negative chapter means none (auto bookmark off, or just saved). */
    @JavascriptInterface fun pending(chapter: Int, offset: Int, fraction: Double) = pending.set(chapter, offset, fraction)

    @JavascriptInterface fun saveSettings(json: String) {
        host.saveSettings(json)
        val theme = parseReaderSettings(json).theme()
        onMain { host.applyTheme(theme) }
    }

    @JavascriptInterface fun bars(shown: Boolean) { host.setBarsShown(shown); onMain { host.onBackStateChanged() } }

    /** Pick mode started or ended; Back ends it first. */
    @JavascriptInterface fun picking(on: Boolean) { host.setPicking(on); onMain { host.onBackStateChanged() } }

    @JavascriptInterface fun haptic() { onMain { host.haptic() } }

    @JavascriptInterface fun translateWith(text: String) { onMain { host.translateWith(text) } }

    @JavascriptInterface fun explainGrammar(text: String, before: String) { onMain { host.explainGrammar(text, before) } }

    @JavascriptInterface fun copyText(text: String) { onMain { host.copyText(text) } }

    @JavascriptInterface fun close() { main.post { host.close() } }
}

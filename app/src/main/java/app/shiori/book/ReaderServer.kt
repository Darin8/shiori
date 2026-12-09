package app.shiori.book

import android.content.res.AssetManager
import android.content.res.Resources
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import app.shiori.R
import java.io.ByteArrayInputStream
import java.util.zip.ZipFile

internal const val ASSETS_ORIGIN = "https://appassets.shiori"
internal const val BOOK_ORIGIN = "https://book.shiori"

/** The app's font, for the reader's bars and sheets (reader.css declares them with @font-face). */
private val FONTS = mapOf(
    "ibm_plex_sans_jp_regular.ttf" to R.font.ibm_plex_sans_jp_regular,
    "ibm_plex_sans_jp_medium.ttf" to R.font.ibm_plex_sans_jp_medium,
)

/** The reader page and the book are different origins, so its fetch() calls need CORS. */
internal fun bookHeaders(): Map<String, String> = mapOf("Access-Control-Allow-Origin" to ASSETS_ORIGIN)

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

/**
 * Serves the reader page (from the app's assets) and the open book (from its EPUB zip) to the WebView, and nothing
 * else: every other URL is refused, so a book cannot reach the network.
 */
internal class ReaderServer(
    private val resources: Resources,
    private val assets: AssetManager,
    private val zip: ZipFile,
) : WebViewClient() {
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

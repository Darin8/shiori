package app.shiori.dict

import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.UnknownHostException
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** A failed download or import, with a message fit to show the user. */
class DictionaryDownloadException(message: String, cause: Throwable? = null) : Exception(message, cause)

private const val MAX_REDIRECTS = 8
private val REDIRECTS = setOf(301, 302, 303, 307, 308)

/**
 * Streams [url] to a new temp file in [cacheDir], following redirects (GitHub's releases/latest/download redirects to
 * its object store). Reports (bytes so far, Content-Length or -1) as it goes. Cancelling the coroutine disconnects and
 * deletes the temp file; so does any failure. Never resumes: upstream rebuilds these files, so a partial one is useless.
 */
suspend fun downloadToCache(url: String, cacheDir: File, onProgress: (done: Long, total: Long) -> Unit): File =
    withContext(Dispatchers.IO) {
        val job = coroutineContext[Job]
        val tmp = File.createTempFile("dict-download", ".zip", cacheDir)
        val conn = AtomicReference<HttpURLConnection?>(null)
        val handle = job?.invokeOnCompletion { conn.get()?.disconnect() }
        try {
            var target = URL(url)
            var redirects = 0
            while (true) {
                val c = (target.openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = false
                    connectTimeout = 15_000
                    readTimeout = 20_000
                    setRequestProperty("User-Agent", "Shiori")
                }
                conn.set(c)
                coroutineContext.ensureActive()
                val code = c.responseCode
                if (code in REDIRECTS) {
                    val next = c.getHeaderField("Location")
                        ?: throw DictionaryDownloadException("The server redirected without saying where.")
                    c.disconnect()
                    if (++redirects > MAX_REDIRECTS) throw DictionaryDownloadException("Too many redirects.")
                    target = URL(target, next)
                    continue
                }
                if (code != 200) throw DictionaryDownloadException("The server answered HTTP $code.")
                val total = c.contentLengthLong
                var done = 0L
                onProgress(0, total)
                c.inputStream.use { input ->
                    tmp.outputStream().use { out ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            coroutineContext.ensureActive()
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            done += n
                            onProgress(done, total)
                        }
                    }
                }
                if (total > 0 && done != total) throw DictionaryDownloadException("The download was cut short. Try again.")
                c.disconnect()
                return@withContext tmp
            }
            @Suppress("UNREACHABLE_CODE")
            throw IllegalStateException()
        } catch (e: Throwable) {
            tmp.delete()
            if (job?.isActive == false) throw CancellationException("Download cancelled")
            throw when (e) {
                is DictionaryDownloadException, is CancellationException -> e
                is UnknownHostException -> DictionaryDownloadException("No network connection.", e)
                is IOException -> DictionaryDownloadException("Download failed: ${e.message ?: "network error"}.", e)
                else -> e
            }
        } finally {
            handle?.dispose()
            conn.get()?.disconnect()
        }
    }

/**
 * Imports a downloaded zip through the same path as "Add dictionary" and deletes it. Not cancellable once started:
 * the importer is one transaction, so it either finishes or leaves nothing.
 */
suspend fun importDownloaded(file: File, db: DictionaryDb): String =
    withContext(NonCancellable + Dispatchers.IO) {
        try {
            FileInputStream(file).use { importYomitanZip(it, db) }
        } catch (e: Exception) {
            throw DictionaryDownloadException("That download isn't a Yomitan dictionary, so nothing was added.", e)
        } finally {
            file.delete()
        }
    }

/** Downloads then imports [r]; [onImporting] fires between the two. Returns the installed title. */
suspend fun downloadAndImport(
    r: RecommendedDictionary,
    cacheDir: File,
    db: () -> DictionaryDb,
    onProgress: (done: Long, total: Long) -> Unit,
    onImporting: () -> Unit,
): String {
    val file = downloadToCache(r.url, cacheDir, onProgress)
    onImporting()
    return importDownloaded(file, db())
}

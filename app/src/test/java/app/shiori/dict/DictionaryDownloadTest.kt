package app.shiori.dict

import androidx.test.core.app.ApplicationProvider
import com.sun.net.httpserver.HttpServer
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DictionaryDownloadTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var server: HttpServer
    private lateinit var cache: File
    private lateinit var db: DictionaryDb
    private val zip = javaClass.getResourceAsStream("/dict/mini-terms.zip")!!.readBytes()
    private val started = CompletableDeferred<Unit>()
    private val base get() = "http://127.0.0.1:${server.address.port}"

    @Before fun setUp() {
        cache = tmp.newFolder("cache")
        db = DictionaryDb(ApplicationProvider.getApplicationContext(), null)
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/ok") { ex -> ex.sendResponseHeaders(200, zip.size.toLong()); ex.responseBody.use { it.write(zip) } }
        server.createContext("/redirect") { ex -> ex.responseHeaders.add("Location", "/hop"); ex.sendResponseHeaders(302, -1); ex.close() }
        server.createContext("/hop") { ex -> ex.responseHeaders.add("Location", "$base/ok"); ex.sendResponseHeaders(307, -1); ex.close() }
        server.createContext("/missing") { ex -> ex.sendResponseHeaders(404, -1); ex.close() }
        server.createContext("/junk") { ex ->
            val b = "not a zip".toByteArray()
            ex.sendResponseHeaders(200, b.size.toLong()); ex.responseBody.use { it.write(b) }
        }
        server.createContext("/short") { ex ->
            // Promises more than it sends, then hangs up.
            ex.sendResponseHeaders(200, zip.size.toLong() + 100)
            ex.responseBody.write(zip); ex.responseBody.flush(); ex.close()
        }
        server.createContext("/slow") { ex ->
            ex.sendResponseHeaders(200, 10_000_000)
            try {
                ex.responseBody.use { out ->
                    repeat(1000) { out.write(ByteArray(10_000)); out.flush(); started.complete(Unit); Thread.sleep(20) }
                }
            } catch (_: IOException) {}
        }
        server.start()
    }

    @After fun tearDown() { server.stop(0); db.close() }

    @Test fun `downloads, reports progress, and imports`() = runBlocking {
        val seen = mutableListOf<Pair<Long, Long>>()
        var importing = false
        val r = RECOMMENDED_DICTIONARIES[0].copy(url = "$base/ok")
        val title = downloadAndImport(r, cache, { db }, { d, t -> seen += d to t }, { importing = true })
        assertEquals("MiniJitendex", title)
        assertTrue(importing)
        assertEquals(zip.size.toLong() to zip.size.toLong(), seen.last())
        assertEquals(listOf("MiniJitendex"), db.dictionaries())
        assertEquals(0, cache.listFiles()!!.size)
    }

    @Test fun `follows redirects`() = runBlocking {
        val f = downloadToCache("$base/redirect", cache) { _, _ -> }
        assertEquals(zip.size.toLong(), f.length())
        f.delete()
        Unit
    }

    @Test fun `http error leaves no temp file`() = runBlocking {
        try { downloadToCache("$base/missing", cache) { _, _ -> }; fail() } catch (e: DictionaryDownloadException) {
            assertTrue(e.message!!.contains("404"))
        }
        assertEquals(0, cache.listFiles()!!.size)
    }

    @Test fun `truncated download fails and leaves no temp file`() = runBlocking {
        try { downloadToCache("$base/short", cache) { _, _ -> }; fail() } catch (e: DictionaryDownloadException) {}
        assertEquals(0, cache.listFiles()!!.size)
    }

    @Test fun `unreachable server is a clear error`() = runBlocking {
        val dead = base
        server.stop(0)
        try { downloadToCache("$dead/ok", cache) { _, _ -> }; fail() } catch (e: DictionaryDownloadException) {
            assertTrue(e.message!!.startsWith("Download failed") || e.message!!.startsWith("No network"))
        }
        assertEquals(0, cache.listFiles()!!.size)
    }

    @Test fun `not a Yomitan zip is rejected and cleaned up`() = runBlocking {
        val r = RECOMMENDED_DICTIONARIES[0].copy(url = "$base/junk")
        try { downloadAndImport(r, cache, { db }, { _, _ -> }, {}); fail() } catch (e: DictionaryDownloadException) {
            assertTrue(e.message!!.contains("isn't a Yomitan dictionary"))
        }
        assertTrue(db.dictionaries().isEmpty())
        assertEquals(0, cache.listFiles()!!.size)
    }

    @Test fun `cancelled download leaves no temp file`() = runBlocking {
        var cancelled = false
        val job = async(Dispatchers.Default) {
            try { downloadToCache("$base/slow", cache) { _, _ -> } } catch (e: CancellationException) { cancelled = true; throw e }
        }
        withTimeout(10_000) { started.await() }
        job.cancel()
        withTimeout(10_000) { job.join() }
        assertTrue(cancelled)
        assertEquals(0, cache.listFiles()!!.size)
    }
}

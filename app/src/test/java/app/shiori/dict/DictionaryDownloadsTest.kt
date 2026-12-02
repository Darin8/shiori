package app.shiori.dict

import androidx.test.core.app.ApplicationProvider
import com.sun.net.httpserver.HttpServer
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DictionaryDownloadsTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var server: HttpServer
    private lateinit var cache: File
    private lateinit var db: DictionaryDb
    private lateinit var scope: CoroutineScope
    private lateinit var downloads: DictionaryDownloads
    private val zip = javaClass.getResourceAsStream("/dict/mini-terms.zip")!!.readBytes()
    private val started = CompletableDeferred<Unit>()
    private val base get() = "http://127.0.0.1:${server.address.port}"
    private fun rec(path: String) = RECOMMENDED_DICTIONARIES[0].copy(url = "$base/$path")

    @Before fun setUp() {
        cache = tmp.newFolder("cache")
        db = DictionaryDb(ApplicationProvider.getApplicationContext(), null)
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        downloads = DictionaryDownloads(cache, { db }, scope)
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/ok") { ex -> ex.sendResponseHeaders(200, zip.size.toLong()); ex.responseBody.use { it.write(zip) } }
        server.createContext("/missing") { ex -> ex.sendResponseHeaders(404, -1); ex.close() }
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

    @After fun tearDown() { scope.cancel(); server.stop(0); db.close() }

    private suspend fun settled() = withTimeout(10_000) { downloads.state.first { it is DownloadState.Done || it is DownloadState.Failed } }

    @Test fun `start, importing, done, and the import counter moves`() = runBlocking {
        assertEquals(DownloadState.Idle, downloads.state.value)
        val r = rec("ok")
        downloads.start(r)
        assertTrue(downloads.state.value is DownloadState.Downloading)
        val done = settled()
        assertEquals(DownloadState.Done(r, "MiniJitendex"), done)
        assertEquals(1, downloads.imports.value)
        assertEquals(listOf("MiniJitendex"), db.dictionaries())
        assertEquals(0, cache.listFiles()!!.size)
    }

    @Test fun `failure is reported and does not count as an import`() = runBlocking {
        downloads.start(rec("missing"))
        val failed = settled() as DownloadState.Failed
        assertTrue(failed.message.contains("404"))
        assertEquals(0, downloads.imports.value)
        assertEquals(0, cache.listFiles()!!.size)
    }

    @Test fun `progress is visible while downloading, a second start is ignored, cancel cleans up`() = runBlocking {
        val r = rec("slow")
        downloads.start(r)
        withTimeout(10_000) { started.await() }
        val progress = withTimeout(10_000) { downloads.state.first { it is DownloadState.Downloading && it.done > 0 } } as DownloadState.Downloading
        assertEquals(10_000_000L, progress.total)
        downloads.start(rec("ok"))
        assertEquals(r, (downloads.state.value as DownloadState.Downloading).dictionary)
        downloads.cancel()
        withTimeout(10_000) { downloads.state.first { it == DownloadState.Idle } }
        assertEquals(0, downloads.imports.value)
        assertEquals(0, cache.listFiles()!!.size)
    }

    @Test fun `a new download can start after a failure`() = runBlocking {
        downloads.start(rec("missing"))
        settled()
        downloads.start(rec("ok"))
        assertTrue(downloads.state.value is DownloadState.Downloading || downloads.state.value is DownloadState.Done)
        withTimeout(10_000) { downloads.state.first { it is DownloadState.Done } }
        assertEquals(1, downloads.imports.value)
    }

    @Test fun `stale temp files are deleted`() {
        File(cache, "dict-download123.zip").writeText("x")
        File(cache, "yomitan456.zip").writeText("x")
        File(cache, "keep.txt").writeText("x")
        DictionaryDownloads.deleteStaleTempFiles(cache)
        assertEquals(listOf("keep.txt"), cache.listFiles()!!.map { it.name })
    }
}

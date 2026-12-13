package app.shiori.dict

import androidx.test.core.app.ApplicationProvider
import com.sun.net.httpserver.HttpServer
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
    private fun rec(path: String) = RECOMMENDED_DICTIONARIES[0].copy(url = "$base/$path", identity = path, title = path)

    @Before fun setUp() {
        cache = tmp.newFolder("cache")
        db = DictionaryDb(ApplicationProvider.getApplicationContext(), null)
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        downloads = DictionaryDownloads(cache, { db }, scope)
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/ok") { ex -> ex.sendResponseHeaders(200, zip.size.toLong()); ex.responseBody.use { it.write(zip) } }
        server.createContext("/missing") { ex -> ex.sendResponseHeaders(404, -1); ex.close() }
        server.createContext("/slow") { ex ->
            ex.sendResponseHeaders(200, 1_000_000)
            try {
                ex.responseBody.use { out ->
                    repeat(100) { out.write(ByteArray(10_000)); out.flush(); started.complete(Unit); Thread.sleep(20) }
                }
            } catch (_: IOException) {}
        }
        server.start()
    }

    @After fun tearDown() { scope.cancel(); server.stop(0); db.close() }

    private val states get() = downloads.states.value
    private fun stateOf(r: RecommendedDictionary) = states[r.identity]
    private suspend fun await(r: RecommendedDictionary, what: (DownloadState?) -> Boolean) =
        withTimeout(30_000) { downloads.states.first { what(it[r.identity]) }[r.identity] }
    private suspend fun settled(r: RecommendedDictionary) = await(r) { it is DownloadState.Done || it is DownloadState.Failed }

    /** A downloads object whose import is a fake that records the order and overlap of imports, and waits for [gate]. */
    private inner class FakeImports(val gate: CompletableDeferred<Unit>? = null) {
        val order = CopyOnWriteArrayList<String>()
        private val running = AtomicInteger()
        val maxRunning = AtomicInteger()
        val downloads = DictionaryDownloads(cache, { db }, scope) { file ->
            val now = running.incrementAndGet()
            maxRunning.updateAndGet { maxOf(it, now) }
            try {
                gate?.await()
                delay(50)
                file.delete()
                "imported"
            } finally {
                running.decrementAndGet()
            }
        }
        init {
            scope.launch {
                downloads.states.collect { map ->
                    map.values.filterIsInstance<DownloadState.Importing>().forEach { if (it.dictionary.identity !in order) order += it.dictionary.identity }
                }
            }
        }
    }

    @Test fun `start, importing, done, and the import counter moves`() = runBlocking {
        assertTrue(states.isEmpty())
        val r = rec("ok")
        downloads.start(r)
        assertTrue(stateOf(r) is DownloadState.Downloading)
        assertEquals(DownloadState.Done(r, "MiniJitendex"), settled(r))
        assertEquals(1, downloads.imports.value)
        assertEquals(listOf("MiniJitendex"), db.dictionaries())
        assertEquals(0, cache.listFiles()!!.size)
    }

    @Test fun `failure is reported and does not count as an import`() = runBlocking {
        val r = rec("missing")
        downloads.start(r)
        val failed = settled(r) as DownloadState.Failed
        assertTrue(failed.message.contains("404"))
        assertEquals(0, downloads.imports.value)
        assertEquals(0, cache.listFiles()!!.size)
    }

    @Test fun `progress is visible while downloading, a second start of the same item is ignored, cancel cleans up`() = runBlocking {
        val r = rec("slow")
        downloads.start(r)
        withTimeout(30_000) { started.await() }
        val progress = await(r) { it is DownloadState.Downloading && it.done > 0 } as DownloadState.Downloading
        assertEquals(1_000_000L, progress.total)
        downloads.start(r)
        assertEquals(1, states.size)
        downloads.cancel(r)
        await(r) { it == null }
        assertEquals(0, downloads.imports.value)
        assertEquals(0, cache.listFiles()!!.size)
    }

    @Test fun `a failed item can be started again`() = runBlocking {
        val r = rec("missing")
        downloads.start(r)
        settled(r)
        downloads.start(r)
        assertTrue(stateOf(r) is DownloadState.Downloading || stateOf(r) is DownloadState.Failed)
        settled(r)
        assertEquals(0, downloads.imports.value)
    }

    @Test fun `several queued items run in the order they were started and show Queued meanwhile`() = runBlocking {
        val fake = FakeImports()
        val (a, b, c) = listOf(rec("ok1"), rec("ok2"), rec("ok3"))
        fake.downloads.startAll(listOf(a, b, c))
        assertTrue(fake.downloads.states.value[c.identity] is DownloadState.Queued)
        withTimeout(30_000) { fake.downloads.imports.first { it == 3 } }
        assertEquals(listOf("ok1", "ok2", "ok3"), fake.order.toList())
        assertTrue(fake.downloads.states.value.values.all { it is DownloadState.Done })
        assertEquals(0, cache.listFiles()!!.size)
    }

    @Test fun `the next item downloads while one imports, but imports never overlap`() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val fake = FakeImports(gate)
        val (a, b, c) = listOf(rec("ok1"), rec("ok2"), rec("ok3"))
        fake.downloads.startAll(listOf(a, b, c))
        withTimeout(30_000) { fake.downloads.states.first { it[a.identity] is DownloadState.Importing } }
        // b has downloaded completely and waits for the importer; c waits for b's download slot.
        val waiting = withTimeout(30_000) {
            fake.downloads.states.first { (it[b.identity] as? DownloadState.Downloading)?.done == zip.size.toLong() }
        }
        assertTrue(waiting[c.identity] is DownloadState.Queued)
        assertEquals(2, cache.listFiles()!!.size)
        gate.complete(Unit)
        withTimeout(30_000) { fake.downloads.imports.first { it == 3 } }
        assertEquals(1, fake.maxRunning.get())
        assertEquals(0, cache.listFiles()!!.size)
    }

    @Test fun `a queued item can be cancelled and the others carry on`() = runBlocking {
        val (slow, queued, ok) = listOf(rec("slow"), rec("ok1"), rec("ok2"))
        downloads.startAll(listOf(slow, queued, ok))
        assertTrue(stateOf(queued) is DownloadState.Queued)
        downloads.cancel(queued)
        await(queued) { it == null }
        downloads.cancel(slow)
        await(slow) { it == null }
        assertEquals(DownloadState.Done(ok, "MiniJitendex"), settled(ok))
        assertNull(stateOf(queued))
        assertEquals(1, downloads.imports.value)
    }

    @Test fun `cancelling the running download lets the next one go ahead`() = runBlocking {
        val (slow, ok) = listOf(rec("slow"), rec("ok"))
        downloads.startAll(listOf(slow, ok))
        withTimeout(30_000) { started.await() }
        downloads.cancel(slow)
        assertTrue(settled(ok) is DownloadState.Done)
        assertNull(stateOf(slow))
        assertEquals(0, cache.listFiles()!!.size)
    }

    @Test fun `a failure does not stop the queue`() = runBlocking {
        val (bad, ok) = listOf(rec("missing"), rec("ok"))
        downloads.startAll(listOf(bad, ok))
        assertTrue(settled(bad) is DownloadState.Failed)
        assertTrue(settled(ok) is DownloadState.Done)
        assertEquals(1, downloads.imports.value)
    }

    @Test fun `Add all skips installed and already queued or running items`() {
        val (a, b, c, d) = RECOMMENDED_DICTIONARIES.take(4)
        val notInstalled = listOf(b, c, d)
        val states = mapOf(
            b.identity to DownloadState.Queued(b),
            c.identity to DownloadState.Failed(c, "x"),
            a.identity to DownloadState.Importing(a),
        )
        assertEquals(listOf(c, d), addAllCandidates(notInstalled, states))
        assertEquals(emptyList<RecommendedDictionary>(), addAllCandidates(emptyList(), states))
    }

    @Test fun `stale temp files are deleted`() {
        File(cache, "dict-download123.zip").writeText("x")
        File(cache, "yomitan456.zip").writeText("x")
        File(cache, "keep.txt").writeText("x")
        DictionaryDownloads.deleteStaleTempFiles(cache)
        assertEquals(listOf("keep.txt"), cache.listFiles()!!.map { it.name })
    }
}

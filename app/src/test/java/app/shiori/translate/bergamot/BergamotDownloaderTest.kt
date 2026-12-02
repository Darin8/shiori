package app.shiori.translate.bergamot

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.zip.GZIPOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BergamotDownloaderTest {
    @get:Rule val tmp = TemporaryFolder()

    private val contents = mapOf(
        "model.jaen.intgemm.alphas.bin" to ByteArray(200_000) { (it * 7).toByte() },
        "vocab.jaen.spm" to "vocab".repeat(1000).toByteArray(),
        "lex.50.50.jaen.s2t.bin" to ByteArray(5_000) { (it % 13).toByte() },
    )
    private val gz = contents.mapValues { (_, v) -> ByteArrayOutputStream().also { o -> GZIPOutputStream(o).use { it.write(v) } }.toByteArray() }
    private fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

    private fun catalog(badSha: String? = null) = BergamotCatalog(
        mapOf(
            "ja-en" to BergamotCatalog.Direction(
                "ja-en",
                contents.map { (name, raw) ->
                    BergamotCatalog.ModelFile(name, "https://h/$name.gz", true, raw.size.toLong(), if (name == badSha) "0".repeat(64) else sha(raw))
                },
                null,
            ),
        ),
    )

    /** Serves the gzip bodies; honours Range; can cut a body short once to simulate a dropped connection. */
    private inner class FakeHttp(var cutAfter: Int? = null) : BergamotDownloader.Http {
        val ranges = mutableListOf<Long>()
        override fun open(url: String, from: Long): BergamotDownloader.Response {
            ranges += from
            val body = gz.getValue(url.substringAfterLast('/').removeSuffix(".gz"))
            if (from >= body.size) return BergamotDownloader.Response(416, null, false, -1)
            var slice = body.copyOfRange(from.toInt(), body.size)
            val cut = cutAfter
            if (cut != null && slice.size > cut) {
                cutAfter = null
                val head = slice.copyOf(cut)
                return BergamotDownloader.Response(if (from > 0) 206 else 200, object : java.io.InputStream() {
                    var i = 0
                    override fun read(): Int = if (i < head.size) head[i++].toInt() and 0xff else throw java.io.IOException("connection reset")
                }, from > 0, slice.size.toLong())
            }
            return BergamotDownloader.Response(if (from > 0) 206 else 200, slice.inputStream(), from > 0, slice.size.toLong())
        }
    }

    @Test fun installsVerifiesAndWritesSentinel() = runTest {
        val cat = catalog()
        val m = BergamotModelManager(tmp.root, cat)
        val progress = mutableListOf<BergamotDownloader.Progress>()
        val out = BergamotDownloader(m, cat, FakeHttp()).install("ja-en") { progress += it }
        assertEquals(BergamotDownloader.Outcome.Success, out)
        assertTrue(m.isInstalled("ja", "en"))
        assertTrue(m.filesFor("ja-en")!!.vocabPath.endsWith("vocab.jaen.spm"))
        assertTrue(File(m.directionDir("ja-en"), "model.jaen.intgemm.alphas.bin").readBytes().contentEquals(contents.getValue("model.jaen.intgemm.alphas.bin")))
        assertFalse(File(tmp.root, "bergamot-ja-en.tmp").exists())
        assertEquals(cat.directions.getValue("ja-en").size, progress.last().done)
    }

    @Test fun resumesAfterDroppedConnection() = runTest {
        val cat = catalog()
        val m = BergamotModelManager(tmp.root, cat)
        val http = FakeHttp(cutAfter = 100)
        val d = BergamotDownloader(m, cat, http)
        assertTrue(d.install("ja-en") is BergamotDownloader.Outcome.Failed)
        assertFalse(m.isInstalled("ja", "en"))
        assertEquals(BergamotDownloader.Outcome.Success, d.install("ja-en"))
        assertTrue(http.ranges.contains(100L)) // second attempt asked for the rest, not the whole file
        assertTrue(m.isInstalled("ja", "en"))
    }

    @Test fun rejectsChecksumMismatch() = runTest {
        val cat = catalog(badSha = "vocab.jaen.spm")
        val m = BergamotModelManager(tmp.root, cat)
        val out = BergamotDownloader(m, cat, FakeHttp()).install("ja-en")
        assertTrue(out is BergamotDownloader.Outcome.Failed)
        assertFalse(m.directionDir("ja-en").exists())
    }

    @Test fun refusesWithoutSpace() = runTest {
        val cat = catalog()
        val m = BergamotModelManager(tmp.root, cat)
        val out = BergamotDownloader(m, cat, FakeHttp(), freeBytes = { 1000L }).install("ja-en")
        assertTrue(out is BergamotDownloader.Outcome.NotEnoughSpace)
    }

    @Test fun bundledCatalogParses() {
        val f = listOf(File("src/main/assets/translate/bergamot-catalog.json"), File("app/src/main/assets/translate/bergamot-catalog.json")).first { it.exists() }
        val c = BergamotCatalog.parse(f.readText())
        assertEquals(setOf("ja-en", "en-ja", "en-zh", "en-ko", "en-es", "en-fr", "en-de"), c.directions.keys)
        c.directions.values.flatMap { it.files }.forEach {
            assertTrue(it.url, it.url.startsWith("https://storage.googleapis.com/moz-fx-translations-data--303e-prod-translations-data/models/"))
            assertTrue(it.gzip)
        }
        val m = BergamotModelManager(File("unused"), c)
        assertEquals(listOf("ja-en", "en-de"), m.requiredDirections("ja", "de"))
    }
}

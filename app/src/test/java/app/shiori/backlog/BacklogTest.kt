package app.shiori.backlog

import android.graphics.Bitmap
import app.shiori.capture.PcmSource
import java.io.File
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class BacklogTest {
    @get:Rule val tmp = TemporaryFolder()

    private val frame = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888)
    private val dir get() = File(tmp.root, "backlog")

    /** 1 kHz, so 0.5 s is 500 samples and the 12 s limit 12000. */
    private class FakeSource : PcmSource {
        override val sampleRate = 1000
        override var position = 0L
        /** Positions below this read as overwritten. */
        var oldest = 0L
        override fun extract(from: Long, to: Long): ShortArray? {
            val f = maxOf(from, oldest)
            val t = minOf(to, position)
            return if (t <= f) null else ShortArray((t - f).toInt()) { 1 }
        }
    }

    private class Encoded(val samples: Int, val rate: Int)

    private val encoded = mutableListOf<Encoded>()
    private var silent = false
    private val shots = mutableListOf<String>()
    private var source: FakeSource? = null

    private fun TestScope.backlog(): Backlog = Backlog(
        dir, backgroundScope, audio = { source },
        encodeVoice = { pcm, rate, out ->
            encoded += Encoded(pcm.size, rate)
            if (!silent) out.writeText("m4a")
            !silent
        },
        writeScreenshot = { _, f -> f.writeText("jpg"); shots += f.name },
        io = StandardTestDispatcher(testScheduler),
        now = { 1_000_000 + currentTime },
    )

    private fun Backlog.offer(text: String) = add(frame, listOf(text))
    private fun Backlog.texts() = entries.value.map { it.text }
    private fun files() = dir.listFiles()!!.map { it.name }.toSet()

    @Test fun `lines are kept newest first with their screenshots`() = runTest {
        val b = backlog()
        b.offer("一行目です"); advanceTimeBy(10); b.offer("二行目です"); runCurrent()
        assertEquals(listOf("二行目です", "一行目です"), b.texts())
        val ids = b.entries.value.map { it.id }
        assertTrue(files().containsAll(ids.map { "$it.jpg" } + "index.json"))
    }

    @Test fun `the lines of a pass are joined and a text under two characters is ignored`() = runTest {
        val b = backlog()
        b.add(frame, listOf(" 上 ", "下です")); b.add(frame, listOf("あ")); b.add(frame, listOf("  ")); runCurrent()
        assertEquals(listOf("上\n下です"), b.texts())
    }

    @Test fun `the backlog survives a restart`() = runTest {
        val first = backlog()
        first.offer("一行目です"); advanceTimeBy(10); first.offer("二行目です"); runCurrent()
        val again = backlog(); runCurrent()
        assertEquals(first.entries.value, again.entries.value)
    }

    @Test fun `repeats are skipped and growing text updates the newest in place`() = runTest {
        val b = backlog()
        b.offer("こんにち"); runCurrent()
        val created = b.entries.value.single()
        advanceTimeBy(50)
        b.offer("こんにち"); b.offer("こんにちは、元気"); b.offer("こんにちは、"); runCurrent()
        val kept = b.entries.value.single()
        assertEquals("こんにちは、元気", kept.text)
        assertEquals(created.id, kept.id)
        assertEquals(created.createdAt, kept.createdAt)
        assertTrue(kept.updatedAt > created.updatedAt)
        assertEquals(2, shots.size)
    }

    @Test fun `a dialogue shown again is not added twice`() = runTest {
        val b = backlog()
        b.offer("一番です"); b.offer("二番です"); b.offer("一番です"); runCurrent()
        assertEquals(listOf("二番です", "一番です"), b.texts())
    }

    @Test fun `only the newest hundred are kept and the files of the rest are deleted`() = runTest {
        val b = backlog()
        repeat(105) { b.offer("行${it}です"); advanceTimeBy(1) }
        runCurrent()
        assertEquals(100, b.entries.value.size)
        assertEquals("行104です", b.entries.value.first().text)
        assertEquals("行5です", b.entries.value.last().text)
        val kept = b.entries.value.map { "${it.id}.jpg" }.toSet()
        assertEquals(kept + "index.json", files())
        assertEquals(100, backlog().also { runCurrent() }.entries.value.size)
    }

    @Test fun `clear deletes every line and file`() = runTest {
        val b = backlog()
        b.offer("一行目です"); b.offer("二行目です"); runCurrent()
        b.clear(); runCurrent()
        assertEquals(emptyList<BacklogEntry>(), b.entries.value)
        assertEquals(setOf("index.json"), files())
        assertEquals(emptyList<BacklogEntry>(), backlog().also { runCurrent() }.entries.value)
    }

    @Test fun `files no entry owns are deleted when the backlog is read`() = runTest {
        dir.mkdirs()
        File(dir, "99.jpg").writeText("x"); File(dir, "99.m4a").writeText("x"); File(dir, "index.json.tmp").writeText("x")
        val b = backlog(); runCurrent()
        assertTrue(b.entries.value.isEmpty())
        assertTrue(files().isEmpty())
    }

    @Test fun `an unreadable index starts an empty backlog`() = runTest {
        dir.mkdirs()
        File(dir, "index.json").writeText("garbage")
        val b = backlog(); runCurrent()
        b.offer("一行目です"); runCurrent()
        assertEquals(listOf("一行目です"), b.texts())
    }

    @Test fun `a line gets the sound from just before it appeared until the next line appeared`() = runTest {
        val src = FakeSource().also { source = it }
        val b = backlog()
        src.position = 2000; b.offer("一行目です"); runCurrent()
        src.position = 5000; b.offer("二行目です"); runCurrent()
        // 1500 until 4500: half a second before each line.
        assertEquals(listOf(3000), encoded.map { it.samples })
        assertEquals(1000, encoded.single().rate)
        val (second, first) = b.entries.value
        assertTrue(first.hasAudio)
        assertFalse(second.hasAudio)
        assertTrue(File(dir, "${first.id}.m4a").exists())
    }

    @Test fun `a clip closes after twelve seconds`() = runTest {
        val src = FakeSource().also { source = it }
        val b = backlog()
        src.position = 1000; b.offer("一行目です"); runCurrent()
        src.position = 100_000
        advanceTimeBy(11_999); runCurrent()
        assertTrue(encoded.isEmpty())
        advanceTimeBy(2); runCurrent()
        assertEquals(listOf(12_000), encoded.map { it.samples })
        assertTrue(b.entries.value.single().hasAudio)
    }

    @Test fun `a clip closes when the recording stops`() = runTest {
        val src = FakeSource().also { source = it }
        val b = backlog()
        src.position = 1000; b.offer("一行目です"); runCurrent()
        src.position = 4000
        b.flushAudio(src); runCurrent()
        assertEquals(listOf(3500), encoded.map { it.samples })
        assertTrue(b.entries.value.single().hasAudio)
        advanceTimeBy(20_000); runCurrent()
        assertEquals(1, encoded.size)
    }

    @Test fun `a window already overwritten gives no clip`() = runTest {
        val src = FakeSource().also { source = it }
        val b = backlog()
        src.position = 1000; b.offer("一行目です"); runCurrent()
        src.position = 4000; src.oldest = 4000
        b.flushAudio(src); runCurrent()
        assertTrue(encoded.isEmpty())
        assertFalse(b.entries.value.single().hasAudio)
    }

    @Test fun `a silent window leaves no clip file`() = runTest {
        val src = FakeSource().also { source = it }
        silent = true
        val b = backlog()
        src.position = 1000; b.offer("一行目です"); runCurrent()
        src.position = 4000
        b.flushAudio(src); runCurrent()
        assertEquals(1, encoded.size)
        assertFalse(b.entries.value.single().hasAudio)
        assertFalse(files().any { it.endsWith(".m4a") })
    }

    @Test fun `without a recording a line has no clip`() = runTest {
        val b = backlog()
        b.offer("一行目です"); advanceTimeBy(20_000); b.offer("二行目です"); runCurrent()
        assertTrue(encoded.isEmpty())
        assertTrue(b.entries.value.none { it.hasAudio })
    }

    @Test fun `the clip of a line that was cleared meanwhile is deleted`() = runTest {
        val src = FakeSource().also { source = it }
        val b = backlog()
        src.position = 1000; b.offer("一行目です"); runCurrent()
        src.position = 4000
        b.flushAudio(src); b.clear(); runCurrent()
        assertTrue(b.entries.value.isEmpty())
        assertEquals(setOf("index.json"), files())
    }

    @Test fun `a growing text keeps its clip window`() = runTest {
        val src = FakeSource().also { source = it }
        val b = backlog()
        src.position = 1000; b.offer("こんにち"); runCurrent()
        src.position = 2000; b.offer("こんにちは、元気"); runCurrent()
        src.position = 4000
        b.flushAudio(src); runCurrent()
        assertEquals(listOf(3500), encoded.map { it.samples })
    }
}

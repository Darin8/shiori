package app.shiori.backlog

import android.graphics.Bitmap
import app.shiori.capture.DecodedPcm
import app.shiori.capture.LineOnset
import app.shiori.capture.PcmSource
import java.io.File
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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

    private class Encoded(val samples: Int, val rate: Int, val onset: LineOnset)

    private val encoded = mutableListOf<Encoded>()
    private var silent = false
    private var failClip = false
    private val sounds = mutableMapOf<String, DecodedPcm>()
    private val shots = mutableListOf<String>()
    private var source: FakeSource? = null

    private fun TestScope.backlog(): Backlog = Backlog(
        dir, backgroundScope, audio = { source },
        encodeVoice = { pcm, rate, onset, out ->
            encoded += Encoded(pcm.size, rate, onset)
            if (silent) null else {
                out.writeText("m4a")
                if (pcm.size > 1000) 500 until pcm.size - 500 else pcm.indices
            }
        },
        encodeClip = { pcm, rate, out ->
            sounds[out.name] = DecodedPcm(pcm, rate)
            if (failClip) false else { out.writeText("m4a"); true }
        },
        decode = { f -> if (f.exists()) sounds[f.name] else null },
        writeScreenshot = { _, f -> f.writeText("jpg"); shots += f.name },
        io = StandardTestDispatcher(testScheduler),
        now = { 1_000_000 + currentTime },
        // The tests' spans start where a line's voice may start; the app keeps more sound before that for hand cuts.
        spanLeadMs = 1_300,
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

    @Test fun `a line is cut once the next one has appeared and its voice had time to end`() = runTest {
        val src = FakeSource().also { source = it }
        val b = backlog()
        src.position = 2000; b.offer("一行目です"); runCurrent()
        src.position = 3000; b.add(frame, emptyList()); runCurrent()
        src.position = 4000; b.offer("一行目です"); runCurrent()
        src.position = 5000; b.offer("二行目です"); runCurrent()
        assertTrue(encoded.isEmpty())
        src.position = 7000
        advanceTimeBy(2000); runCurrent()
        // The first line had no pass before it, so its voice starts within 1.3 s before its detection at 2000.
        val e = encoded.single()
        assertEquals(1000, e.rate)
        assertEquals(6300, e.samples) // 700 until 7000
        assertEquals(LineOnset(from = 0, to = 1800, cutOff = 2000), e.onset)
        val (second, first) = b.entries.value
        assertTrue(first.hasAudio)
        assertFalse(second.hasAudio)
        assertTrue(File(dir, "${first.id}.m4a").exists())
    }

    @Test fun `the pass before a line is the last one even when it read nothing or only repeats`() = runTest {
        val src = FakeSource().also { source = it }
        val b = backlog()
        src.position = 1000; b.offer("一行目です"); runCurrent()
        src.position = 2000; b.add(frame, emptyList())
        src.position = 3000; b.add(frame, listOf("あ"))
        src.position = 4000; b.offer("一行目です")
        src.position = 10_000; b.offer("二行目です"); runCurrent()
        // Already long after the cut-off: cut at once.
        val e = encoded.single()
        // The pass before the second line was the repeat at 4000; the span is from 0 (the lead reaches before the held sound) until the position 10000.
        assertEquals(LineOnset(from = -300, to = 1500, cutOff = 2700), e.onset)
        assertEquals(10000, e.samples)
    }

    @Test fun `a growing text keeps the onset of its first pass`() = runTest {
        val src = FakeSource().also { source = it }
        val b = backlog()
        src.position = 1000; b.offer("こんにち"); runCurrent()
        src.position = 2000; b.offer("こんにちは、元気"); runCurrent()
        src.position = 4000
        b.flushAudio(src); runCurrent()
        assertEquals(listOf(LineOnset(from = -300, to = 1500, cutOff = null)), encoded.map { it.onset })
        assertEquals(listOf(4000), encoded.map { it.samples })
    }

    @Test fun `the passes of a growing text still count as passes before the next line`() = runTest {
        val src = FakeSource().also { source = it }
        val b = backlog()
        src.position = 1000; b.offer("こんにち"); runCurrent()
        src.position = 2000; b.offer("こんにちは、元気"); runCurrent()
        src.position = 9000; b.offer("次の行です"); runCurrent()
        assertEquals(listOf(LineOnset(from = -300, to = 1500, cutOff = 700)), encoded.map { it.onset })
    }

    @Test fun `a clip with no next line is cut fifteen seconds after its line was seen`() = runTest {
        val src = FakeSource().also { source = it }
        val b = backlog()
        src.position = 1000; b.offer("一行目です"); runCurrent()
        src.position = 100_000
        advanceTimeBy(14_999); runCurrent()
        assertTrue(encoded.isEmpty())
        advanceTimeBy(2); runCurrent()
        // From the start of the held sound (the lead reaches before it) to 12.75 s after the detection.
        assertEquals(listOf(13_750), encoded.map { it.samples })
        assertTrue(b.entries.value.single().hasAudio)
    }

    @Test fun `a clip closes when the recording stops, the waiting ones with it`() = runTest {
        val src = FakeSource().also { source = it }
        val b = backlog()
        src.position = 1000; b.offer("一行目です"); runCurrent()
        src.position = 2900; b.add(frame, emptyList())
        src.position = 3000; b.offer("二行目です"); runCurrent()
        assertTrue(encoded.isEmpty())
        src.position = 3500
        b.flushAudio(src); runCurrent()
        assertEquals(listOf(LineOnset(-300, 1500, 1600), LineOnset(0, 1900, null)), encoded.map { it.onset })
        assertTrue(b.entries.value.all { it.hasAudio })
        advanceTimeBy(20_000); runCurrent()
        assertEquals(2, encoded.size)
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

    @Test fun `a window clipped by the ring is measured from where the sound really starts`() = runTest {
        val src = FakeSource().also { source = it }
        val b = backlog()
        src.position = 1000; b.offer("一行目です"); runCurrent()
        src.position = 4000; src.oldest = 700
        b.flushAudio(src); runCurrent()
        assertEquals(LineOnset(from = -1000, to = 800, cutOff = null), encoded.single().onset)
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
        assertFalse(files().any { it.endsWith(".m4a") && !it.endsWith(".span.m4a") })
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

    @Test fun `clearing cancels the cut of a line that was waiting`() = runTest {
        val src = FakeSource().also { source = it }
        val b = backlog()
        src.position = 1000; b.offer("一行目です"); runCurrent()
        src.position = 1100; b.offer("二行目です"); runCurrent()
        b.clear(); runCurrent()
        src.position = 10_000
        advanceTimeBy(20_000); runCurrent()
        assertTrue(encoded.isEmpty())
    }

    @Test fun `misreads of one line stay one line, show the most read text and share one clip`() = runTest {
        val src = FakeSource().also { source = it }
        val b = backlog()
        src.position = 2000; b.offer("では水OS一M0Sとの主容分難作業に入ります"); runCurrent()
        src.position = 2500; b.offer("では水OS一M0Sとの主客分離作業に入ります"); runCurrent()
        src.position = 3000; b.offer("では尾0S一MのSとの主客分離作業に入ります"); runCurrent()
        src.position = 3500; b.offer("では水OS一M0Sとの主客分離作業に入ります"); runCurrent()
        assertEquals(listOf("では水OS一M0Sとの主客分離作業に入ります"), b.texts())
        src.position = 6000; b.offer("了解しました、始めます"); runCurrent()
        src.position = 9500
        advanceTimeBy(4000); runCurrent()
        // One clip: onset from the first read (detected at 2000, span from 700), cut off 1.3 s before the pass before the next line (3500).
        val e = encoded.single()
        assertEquals(LineOnset(from = 0, to = 1800, cutOff = 1500), e.onset)
    }

    /** One line cut on flush: a 3500-sample span (1500 until 5000) with the fake's clip at 500 until 3000. */
    private fun TestScope.cutOneLine(): Pair<Backlog, BacklogEntry> {
        val src = FakeSource().also { source = it }
        val b = backlog()
        src.position = 2000; b.offer("一行目です"); runCurrent()
        src.position = 5000; b.flushAudio(src); runCurrent()
        return b to b.entries.value.single()
    }

    @Test fun `the sound around a line is kept as its span with the clip's place in it`() = runTest {
        val (_, e) = cutOneLine()
        assertTrue(e.hasSpan)
        assertEquals(500L, e.clipFromMs)
        assertEquals(3800L, e.clipToMs)
        assertEquals(e.clipFromMs, e.autoFromMs)
        assertEquals(e.clipToMs, e.autoToMs)
        assertEquals(4300, sounds["${e.id}.span.m4a"]!!.pcm.size)
        assertTrue(File(dir, "${e.id}.span.m4a").exists())
    }

    @Test fun `a window without a voice still keeps its span`() = runTest {
        silent = true
        val (_, e) = cutOneLine()
        assertFalse(e.hasAudio)
        assertTrue(e.hasSpan)
        assertNull(e.clipFromMs)
        assertTrue(File(dir, "${e.id}.span.m4a").exists())
    }

    @Test fun `a span is deleted with its entry on clear`() = runTest {
        val (b, _) = cutOneLine()
        b.clear(); runCurrent()
        assertEquals(setOf("index.json"), files())
    }

    @Test fun `the span of an entry past the cap is deleted`() = runTest {
        val src = FakeSource().also { source = it }
        val b = backlog()
        repeat(102) {
            src.position += 2000; b.offer("行${it}です"); runCurrent()
            src.position += 2000; b.flushAudio(src); runCurrent()
        }
        val kept = b.entries.value.flatMap { listOf("${it.id}.jpg", "${it.id}.m4a", "${it.id}.span.m4a") }.toSet()
        assertEquals(100, b.entries.value.size)
        assertEquals(kept + "index.json", files())
    }

    @Test fun `spans no entry owns are swept and a missing span is forgotten when the backlog is read`() = runTest {
        val (_, e) = cutOneLine()
        File(dir, "77.span.m4a").writeText("x")
        File(dir, "${e.id}.span.m4a").delete()
        val again = backlog(); runCurrent()
        assertFalse(File(dir, "77.span.m4a").exists())
        val reread = again.entries.value.single()
        assertFalse(reread.hasSpan)
        assertNull(reread.clipFromMs)
        assertTrue(reread.hasAudio)
    }

    @Test fun `loadSpan gives the sound with the saved and the automatic range`() = runTest {
        val (b, e) = cutOneLine()
        val span = b.loadSpan(e.id)!!
        assertEquals(4300, span.pcm.size)
        assertEquals(1000, span.sampleRate)
        assertEquals(500 to 3800, span.from to span.to)
        assertEquals(500 to 3800, span.autoFrom to span.autoTo)
    }

    @Test fun `without a clip the range is the middle three seconds and there is no automatic cut`() = runTest {
        silent = true
        val (b, e) = cutOneLine()
        val span = b.loadSpan(e.id)!!
        assertEquals(650 to 3650, span.from to span.to)
        assertNull(span.autoFrom)
    }

    @Test fun `saving a clip re-encodes that part of the span and keeps the automatic cut`() = runTest {
        val (b, e) = cutOneLine()
        var saved = false
        launch { saved = b.saveClip(e.id, 1000, 2200) }
        runCurrent()
        assertTrue(saved)
        val now = b.entries.value.single()
        assertEquals(1000L, now.clipFromMs)
        assertEquals(2200L, now.clipToMs)
        assertEquals(500L, now.autoFromMs)
        assertEquals(1200, sounds["${e.id}.m4a.tmp"]!!.pcm.size)
        assertEquals(now, backlog().also { runCurrent() }.entries.value.single())
        assertFalse(files().any { it.endsWith(".tmp") })
    }

    @Test fun `saving a clip makes a clip where none was found`() = runTest {
        silent = true
        val (b, e) = cutOneLine()
        assertFalse(e.hasAudio)
        var saved = false
        launch { saved = b.saveClip(e.id, 0, 1000) }
        runCurrent()
        assertTrue(saved)
        assertTrue(b.entries.value.single().hasAudio)
        assertTrue(File(dir, "${e.id}.m4a").exists())
    }

    @Test fun `a clip that can't be saved leaves the entry as it was`() = runTest {
        val (b, e) = cutOneLine()
        failClip = true
        var failed = true
        launch { failed = b.saveClip(e.id, 1000, 2000) }
        runCurrent()
        assertFalse(failed)
        assertEquals(e, b.entries.value.single())
        failClip = false
        var empty = true
        launch { empty = b.saveClip(e.id, 5, 5) }
        runCurrent()
        assertFalse(empty)
        var unknown = true
        launch { unknown = b.saveClip(1, 0, 100) }
        runCurrent()
        assertFalse(unknown)
    }
}

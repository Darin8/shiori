package app.shiori.session

import android.graphics.Bitmap
import app.shiori.ocr.Box
import app.shiori.ocr.OcrChar
import app.shiori.ocr.OcrEngine
import app.shiori.ocr.OcrLine
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class OcrSessionTest {
    private val log = mutableListOf<String>()
    private val frame = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)
    private var mode = OcrMode.HOTKEY
    private var active = true
    private var focused: String? = "com.game"
    private var hidden = false
    private var focusFails = false
    /** True: every frame looks different from the last, so the gate never skips; false: the same frame every time. */
    private var frameChanges = true
    private var frameSig = 0
    private val gate = LiveGate { _, _ ->
        if (frameChanges) frameSig++
        listOf(ByteArray(4) { frameSig.toByte() })
    }
    private val games = mutableListOf<String?>()

    private fun line(text: String, left: Float): OcrLine {
        val chars = text.mapIndexed { i, c -> OcrChar(c.toString(), Box(left + 10f * i, 0f, left + 10f * (i + 1), 10f)) }
        return OcrLine(text, Box(left, 0f, left + 10f * text.length, 10f), chars, false)
    }

    private val ui = object : TapUi {
        var open = false
        var shown: List<OcrLine>? = null
        var shownFrame: Bitmap? = null
        var canShow: (() -> Boolean)? = null
        override val popupOpen: Boolean get() = open
        override fun update(frame: Bitmap, lines: List<OcrLine>, canShow: () -> Boolean) {
            log += "update"; shown = lines; shownFrame = frame; this.canShow = canShow
        }
        override fun closePopup() { log += "closePopup"; open = false }
        override fun clear() { log += "clear"; open = false }
        override fun requestConsent() { log += "consent" }
    }

    private fun TestScope.session(
        capture: suspend () -> Bitmap? = { log += "capture"; frame },
        ocr: OcrEngine = OcrEngine { log += "ocr"; listOf(line("はい", 0f)) },
        region: (String?) -> List<Box> = { if (mode == OcrMode.LIVE) screenRegion else emptyList() },
        onFrame: (Bitmap, String?) -> Unit = { _, _ -> log += "save" },
        onCaptured: (Bitmap, String?) -> Unit = { _, _ -> },
        onLines: (Bitmap, List<OcrLine>, String?) -> Unit = { _, _, _ -> },
        cost: CostMeter? = null,
    ) = OcrSession(
        capture, ocr, ui, { if (focusFails) error("windows gone") else focused }, this, { mode }, { active },
        io = StandardTestDispatcher(testScheduler), region = region, onFrame = onFrame, onCaptured = onCaptured, onLines = onLines,
        onGame = { games += it; hidden = false }, hidden = { hidden },
        now = { currentTime }, log = { log += it }, cost = cost, gate = gate,
    )

    private class CountingEngine : OcrEngine {
        var reads = 0
        var resets = 0
        var lastLive: Boolean? = null
        var lastRegions: List<Box>? = null
        override suspend fun read(frame: Bitmap) = emptyList<OcrLine>()
        override suspend fun read(frame: Bitmap, ctx: app.shiori.ocr.ReadContext): List<OcrLine> {
            reads++; lastLive = ctx.live; lastRegions = ctx.regions
            return listOf(OcrLine("はい", Box(0f, 0f, 20f, 10f), emptyList(), false))
        }
        override fun reset() { resets++ }
    }

    private val screenRegion = listOf(Box(0f, 0f, 12f, 8f))

    private fun passes() = log.count { it == "update" }
    private fun ocrs() = log.count { it == "ocr" }

    @Test
    fun `hotkey mode press runs one capture and OCR and refreshes the layer`() = runTest {
        val s = session()
        s.onHotkey(); advanceUntilIdle()
        assertEquals(listOf("capture", "ocr", "update", "save"), log)
        assertSame(frame, ui.shownFrame)
        assertEquals(listOf("はい"), ui.shown!!.map { it.text })
    }

    @Test
    fun `hotkey mode keeps the layer until the next press and each press refreshes it`() = runTest {
        val s = session()
        s.onHotkey(); advanceUntilIdle()
        advanceTimeBy(60_000)
        assertEquals(1, passes())
        assertFalse(log.contains("clear"))
        s.onHotkey(); advanceUntilIdle()
        assertEquals(2, passes())
    }

    @Test
    fun `hotkey while a popup is open only closes the popup`() = runTest {
        val s = session()
        s.onHotkey(); advanceUntilIdle(); log.clear()
        ui.open = true
        s.onHotkey(); advanceUntilIdle()
        assertEquals(listOf("closePopup"), log)
    }

    @Test
    fun `a press while a pass is running is ignored`() = runTest {
        val gate = CompletableDeferred<Bitmap?>()
        var captures = 0
        val s = session(capture = { captures++; gate.await() })
        s.onHotkey(); advanceUntilIdle()
        s.onHotkey(); s.onHotkey(); advanceUntilIdle()
        assertEquals(1, captures)
        gate.complete(frame); advanceUntilIdle()
        assertEquals(1, passes())
    }

    @Test
    fun `no capture session asks for consent`() = runTest {
        active = false
        val s = session(capture = { null })
        s.onHotkey(); advanceUntilIdle()
        assertEquals(listOf("consent"), log)
    }

    @Test
    fun `a capture timeout during a running session does not open the consent screen`() = runTest {
        val s = session(capture = { null })
        s.onHotkey(); advanceUntilIdle()
        assertEquals(emptyList<String>(), log)
    }

    @Test
    fun `OCR failure still refreshes with no lines`() = runTest {
        val s = session(ocr = OcrEngine { throw IllegalStateException("boom") })
        s.onHotkey(); advanceUntilIdle()
        assertEquals(emptyList<OcrLine>(), ui.shown)
    }

    @Test
    fun `region filters lines`() = runTest {
        val s = session(
            ocr = OcrEngine { listOf(line("はい", 0f), line("いいえ", 500f)) },
            region = { pkg -> if (pkg == "com.game") listOf(Box(400f, 0f, 700f, 20f)) else emptyList() },
        )
        s.onHotkey(); advanceUntilIdle()
        assertEquals(listOf("いいえ"), ui.shown!!.map { it.text })
    }

    @Test
    fun `a result that arrives under a popup is dropped`() = runTest {
        val gate = CompletableDeferred<Bitmap?>()
        val s = session(capture = { gate.await() })
        s.onHotkey(); advanceUntilIdle()
        ui.open = true
        gate.complete(frame); advanceUntilIdle()
        assertFalse(log.contains("update"))
    }

    @Test
    fun `stop while a pass is in flight drops its result`() = runTest {
        val gate = CompletableDeferred<Bitmap?>()
        val s = session(capture = { gate.await() })
        s.onHotkey(); advanceUntilIdle()
        s.stop()
        gate.complete(frame); advanceUntilIdle()
        assertFalse(log.contains("update"))
    }

    @Test
    fun `hiding between the check and the posted update shows nothing`() = runTest {
        val s = session()
        s.onHotkey(); advanceUntilIdle()
        val canShow = ui.canShow!!
        assertTrue(canShow())
        hidden = true // Recents transition handled on main
        assertFalse(canShow())
    }

    @Test
    fun `stop between the check and the posted update shows nothing`() = runTest {
        val s = session()
        s.onHotkey(); advanceUntilIdle()
        val canShow = ui.canShow!!
        assertTrue(canShow())
        s.stop()
        assertFalse(canShow())
    }

    @Test
    fun `a popup opening or the capture session ending before the posted update shows nothing`() = runTest {
        val s = session()
        s.onHotkey(); advanceUntilIdle()
        val canShow = ui.canShow!!
        ui.open = true
        assertFalse(canShow())
        ui.open = false
        assertTrue(canShow())
        active = false
        assertFalse(canShow())
    }


    @Test
    fun `stop racing a hotkey capture does not open the consent screen`() = runTest {
        val gate = CompletableDeferred<Bitmap?>()
        val s = session(capture = { gate.await() })
        s.onHotkey(); advanceUntilIdle()
        active = false
        s.stop()
        gate.complete(null); advanceUntilIdle()
        assertFalse(log.contains("consent"))
    }

    @Test
    fun `a throwing focus read on a hotkey press is swallowed`() = runTest {
        focusFails = true
        val s = session()
        s.onHotkey(); advanceUntilIdle()
        assertFalse(log.contains("capture"))
    }

    @Test
    fun `after being away a pass runs and rebinds to the newly focused game`() = runTest {
        val s = session()
        focused = "com.a"
        s.onHotkey(); advanceUntilIdle()
        s.onAway()
        focused = "com.b"
        log.clear()
        s.onHotkey(); advanceUntilIdle()
        assertEquals(listOf("com.a", "com.b"), games)
        assertEquals(1, passes())
    }


    @Test
    fun `hotkey after returning to a game shows the layer`() = runTest {
        val s = session()
        focused = null
        s.onHotkey(); advanceUntilIdle()
        assertEquals(0, passes())
        s.onAway()
        hidden = true
        focused = "com.game"
        s.onHotkey(); advanceUntilIdle()
        assertEquals(1, passes())
        assertTrue(ui.canShow!!())
    }


    @Test
    fun `hotkey passes always read fresh, without settling`() = runTest {
        val eng = CountingEngine()
        val s = session(ocr = eng, region = { screenRegion })
        s.onHotkey(); advanceUntilIdle()
        assertEquals(false, eng.lastLive)
        s.onHotkey(); advanceUntilIdle()
        assertEquals(2, eng.reads)
    }

    @Test
    fun `the engine cache resets when the game changes and on stop`() = runTest {
        val eng = CountingEngine()
        val s = session(ocr = eng)
        s.onHotkey(); advanceUntilIdle()
        val first = eng.resets
        s.onHotkey(); advanceUntilIdle()
        assertEquals(first, eng.resets)
        focused = "com.other"
        s.onHotkey(); advanceUntilIdle()
        assertEquals(first + 1, eng.resets)
        s.stop()
        assertEquals(first + 2, eng.resets)
    }


    @Test
    fun `live reads at once and then keeps going with a short pause between passes`() = runTest {
        mode = OcrMode.LIVE
        val s = session()
        s.onSessionStarted(); runCurrent()
        assertEquals(1, ocrs())
        advanceTimeBy(249); runCurrent()
        assertEquals(1, ocrs())
        advanceTimeBy(1); runCurrent()
        assertEquals(2, ocrs())
        advanceTimeBy(750); runCurrent()
        assertEquals(5, ocrs())
        s.stop()
    }

    @Test
    fun `the pause starts when a pass completes, not on a fixed grid`() = runTest {
        mode = OcrMode.LIVE
        val s = session(capture = { delay(100); log += "capture"; frame })
        s.onSessionStarted(); runCurrent()
        advanceTimeBy(100); runCurrent()
        assertEquals(1, ocrs()) // pass 1 ends at 100, the next capture starts at 350
        advanceTimeBy(249); runCurrent()
        assertEquals(1, log.count { it == "capture" })
        advanceTimeBy(1); runCurrent()
        advanceTimeBy(100); runCurrent()
        assertEquals(2, ocrs())
        s.stop()
    }

    @Test
    fun `an unchanged frame skips detection but still reports the pass, without text`() = runTest {
        mode = OcrMode.LIVE
        frameChanges = false
        val seen = mutableListOf<List<String>>()
        val meter = CostMeter({ }, { 0L }, { currentTime }, { "b" })
        val s = session(onLines = { _, l, _ -> seen += l.map { it.text } }, cost = meter)
        s.onSessionStarted(); runCurrent()
        advanceTimeBy(500); runCurrent()
        assertEquals(3, log.count { it == "capture" })
        assertEquals(1, ocrs())
        assertEquals(1, passes())
        // Repeating the text would count as more reads of it in the Backlog.
        assertEquals(listOf(listOf("はい"), emptyList(), emptyList()), seen)
        assertEquals(2, log.count { it == "cost skip unchanged" })
        s.stop()
    }

    @Test
    fun `a skipped pass still reports the captured frame`() = runTest {
        mode = OcrMode.LIVE
        frameChanges = false
        var captured = 0
        val s = session(onCaptured = { _, _ -> captured++ })
        s.onSessionStarted(); advanceTimeBy(500); runCurrent()
        assertEquals(3, captured)
        s.stop()
    }

    @Test
    fun `a changed frame is read again`() = runTest {
        mode = OcrMode.LIVE
        frameChanges = false
        var text = "はい"
        val s = session(ocr = OcrEngine { log += "ocr"; listOf(line(text, 0f)) }, region = { emptyList() })
        s.onSessionStarted(); advanceTimeBy(500); runCurrent()
        assertEquals(1, ocrs())
        frameChanges = true; text = "いいえ"
        advanceTimeBy(250); runCurrent()
        assertEquals(2, ocrs())
        assertEquals(listOf("いいえ"), ui.shown!!.map { it.text })
        s.stop()
    }

    @Test
    fun `ten passes without text slow live to a second, text on screen keeps it at a quarter`() = runTest {
        mode = OcrMode.LIVE
        frameChanges = false
        var text: String? = null
        val s = session(ocr = OcrEngine { log += "ocr"; listOfNotNull(text?.let { line(it, 0f) }) }, region = { emptyList() })
        fun captures() = log.count { it == "capture" }
        s.onSessionStarted(); advanceTimeBy(2500); runCurrent()
        assertEquals(10, captures()) // passes at 0..2250 found no text; the tenth starts the long pause
        frameChanges = true; text = "いいえ"
        advanceTimeBy(749); runCurrent()
        assertEquals(10, captures())
        advanceTimeBy(1); runCurrent()
        assertEquals(11, captures())
        // The line stays up unchanged while its voice plays: still a quarter second, so the next line is caught at once.
        frameChanges = false
        advanceTimeBy(2500); runCurrent()
        assertEquals(21, captures())
        s.stop()
    }

    @Test
    fun `a hotkey read makes the next live pass read in full`() = runTest {
        mode = OcrMode.LIVE
        frameChanges = false
        val s = session()
        s.onSessionStarted(); runCurrent()
        s.onHotkey(); runCurrent()
        assertEquals(2, ocrs())
        advanceTimeBy(250); runCurrent()
        assertEquals(3, ocrs())
        s.stop()
    }

    @Test
    fun `a failed read is tried again on the unchanged frame`() = runTest {
        mode = OcrMode.LIVE
        frameChanges = false
        var fail = true
        val s = session(ocr = OcrEngine { log += "ocr"; if (fail) error("boom"); listOf(line("はい", 0f)) })
        s.onSessionStarted(); runCurrent()
        fail = false
        advanceTimeBy(250); runCurrent()
        assertEquals(2, ocrs())
        s.stop()
    }

    @Test
    fun `live passes read the regions without settling and hold nothing back`() = runTest {
        mode = OcrMode.LIVE
        val eng = CountingEngine()
        val s = session(ocr = eng)
        s.onSessionStarted(); runCurrent()
        assertEquals(false, eng.lastLive)
        assertEquals(screenRegion, eng.lastRegions)
        s.stop()
    }

    @Test
    fun `no second pass starts while one is in flight`() = runTest {
        mode = OcrMode.LIVE
        val gate = CompletableDeferred<Unit>()
        var reads = 0
        val eng = object : OcrEngine {
            override suspend fun read(frame: Bitmap) = emptyList<OcrLine>()
            override suspend fun read(frame: Bitmap, ctx: app.shiori.ocr.ReadContext): List<OcrLine> {
                reads++; gate.await(); return emptyList()
            }
        }
        val s = session(ocr = eng)
        s.onSessionStarted(); runCurrent()
        advanceTimeBy(30_000); runCurrent()
        assertEquals(1, reads)
        gate.complete(Unit); runCurrent()
        advanceTimeBy(250); runCurrent()
        assertEquals(2, reads)
        s.stop()
    }

    @Test
    fun `stop ends live`() = runTest {
        mode = OcrMode.LIVE
        val s = session()
        s.onSessionStarted(); runCurrent()
        s.stop(); s.stop()
        assertFalse(s.liveOn)
        assertEquals(2, log.count { it == "clear" })
        log.clear()
        advanceTimeBy(60_000); runCurrent()
        assertEquals(emptyList<String>(), log)
    }

    @Test
    fun `live with no regions reads the whole screen`() = runTest {
        mode = OcrMode.LIVE
        val s = session(region = { emptyList() })
        s.onSessionStarted(); runCurrent()
        assertEquals(1, ocrs())
        s.stop()
    }

    @Test
    fun `live frames are not saved`() = runTest {
        mode = OcrMode.LIVE
        val s = session()
        s.onSessionStarted(); advanceTimeBy(9000); runCurrent()
        assertFalse(log.contains("save"))
        s.stop()
    }

    @Test
    fun `live does not read while a popup is open and reads again once it closes`() = runTest {
        mode = OcrMode.LIVE
        val s = session()
        s.onSessionStarted(); runCurrent()
        ui.open = true
        log.clear()
        advanceTimeBy(30_000); runCurrent()
        assertFalse(log.contains("capture"))
        assertFalse(log.contains("ocr"))
        ui.open = false
        advanceTimeBy(1000); runCurrent()
        assertTrue(log.contains("ocr"))
        s.stop()
    }

    @Test
    fun `identical live passes cause one ui update`() = runTest {
        mode = OcrMode.LIVE
        val s = session()
        s.onSessionStarted(); advanceTimeBy(12_000); runCurrent()
        assertTrue(ocrs() >= 5)
        assertEquals(1, passes())
        s.stop()
    }

    @Test
    fun `a live pass that finds different text updates the layer`() = runTest {
        mode = OcrMode.LIVE
        var text = "はい"
        val s = session(ocr = OcrEngine { log += "ocr"; listOf(line(text, 0f)) }, region = { listOf(Box(0f, 0f, 100f, 20f)) })
        s.onSessionStarted(); runCurrent()
        text = "いいえ"
        advanceTimeBy(250); runCurrent()
        assertEquals(2, passes())
        assertEquals(listOf("いいえ"), ui.shown!!.map { it.text })
        s.stop()
    }

    @Test
    fun `a refused posted update makes the next identical live pass push its lines again`() = runTest {
        mode = OcrMode.LIVE
        val s = session()
        s.onSessionStarted(); runCurrent()
        assertEquals(1, passes())
        ui.open = true
        assertFalse(ui.canShow!!()) // main thread refused it: the layer does not hold these lines
        ui.open = false
        advanceTimeBy(250); runCurrent()
        assertEquals(2, passes())
        s.stop()
    }

    @Test
    fun `live without a capture session asks for consent and does not run`() = runTest {
        mode = OcrMode.LIVE
        active = false
        val s = session(capture = { null })
        s.onSessionStarted(); runCurrent()
        assertTrue(log.contains("consent"))
        assertFalse(s.liveOn)
        s.stop()
    }

    @Test
    fun `switching the mode to hotkey stops live and switching back restarts it`() = runTest {
        mode = OcrMode.LIVE
        val s = session()
        s.onSessionStarted(); runCurrent()
        assertTrue(s.liveOn)
        mode = OcrMode.HOTKEY
        s.onSettingsChanged()
        assertFalse(s.liveOn)
        mode = OcrMode.LIVE
        s.onSettingsChanged(); runCurrent()
        assertTrue(s.liveOn)
        s.stop()
    }

    @Test
    fun `hotkey mode never starts live on session start`() = runTest {
        val s = session()
        s.onSessionStarted(); advanceTimeBy(30_000); runCurrent()
        assertFalse(s.liveOn)
        assertEquals(0, ocrs())
    }

    @Test
    fun `the hotkey in live mode reads the whole screen once, ignoring regions, and keeps live running`() = runTest {
        mode = OcrMode.LIVE
        val eng = CountingEngine()
        val s = session(ocr = eng)
        s.onSessionStarted(); runCurrent()
        assertEquals(screenRegion, eng.lastRegions)
        s.onHotkey(); runCurrent()
        assertEquals(emptyList<Box>(), eng.lastRegions)
        assertEquals(2, eng.reads)
        assertTrue(s.liveOn)
        advanceTimeBy(250); runCurrent()
        assertEquals(screenRegion, eng.lastRegions)
        s.stop()
    }

    @Test
    fun `the hotkey in live mode works with no regions`() = runTest {
        mode = OcrMode.LIVE
        val s = session(region = { emptyList() })
        s.onSessionStarted(); runCurrent()
        s.onHotkey(); runCurrent()
        assertEquals(2, passes()) // the first live pass, then the hotkey's
        s.stop()
    }

    @Test
    fun `in live mode the hotkey with a popup open only closes the popup`() = runTest {
        mode = OcrMode.LIVE
        val s = session()
        s.onSessionStarted(); runCurrent()
        log.clear()
        ui.open = true
        s.onHotkey(); runCurrent()
        assertEquals(listOf("closePopup"), log)
        assertTrue(s.liveOn)
        s.stop()
    }

    @Test
    fun `a throwing focus read never ends live`() = runTest {
        mode = OcrMode.LIVE
        val s = session()
        s.onSessionStarted(); runCurrent()
        focusFails = true
        advanceTimeBy(30_000); runCurrent()
        assertEquals(1, ocrs())
        assertTrue(s.liveOn)
        focusFails = false
        advanceTimeBy(1000); runCurrent()
        assertTrue(ocrs() >= 2)
        s.stop()
    }

    @Test
    fun `a pass skips while the launcher, recents or our app is focused`() = runTest {
        focused = null
        val s = session()
        s.onHotkey(); advanceUntilIdle()
        assertEquals(emptyList<String>(), log)
        assertEquals(emptyList<String?>(), games)
        mode = OcrMode.LIVE
        s.onSessionStarted(); advanceTimeBy(30_000); runCurrent()
        assertFalse(log.contains("capture"))
        s.stop()
    }

    @Test
    fun `live reads again when the game comes back in front`() = runTest {
        mode = OcrMode.LIVE
        val s = session()
        s.onSessionStarted(); runCurrent()
        assertEquals(1, ocrs())
        focused = null
        s.onAway()
        advanceTimeBy(30_000); runCurrent()
        assertEquals(1, ocrs())
        focused = "com.game"
        advanceTimeBy(1000); runCurrent()
        assertTrue(ocrs() >= 2)
        assertEquals(2, passes()) // the layer was cleared by onAway, so the same text is pushed again
        s.stop()
    }

    @Test
    fun `live started in Shiori then switching to another game rebinds and reads on the next tick`() = runTest {
        mode = OcrMode.LIVE
        focused = null // Shiori in front
        val s = session()
        s.onSessionStarted(); advanceTimeBy(9000); runCurrent()
        assertEquals(0, ocrs())
        // The gate is still bound to the game read earlier: it stays hidden until something rebinds it.
        games += "com.old"
        hidden = true
        focused = "com.new"
        advanceTimeBy(1000); runCurrent()
        assertTrue(ocrs() >= 1)
        assertEquals("com.new", games.last())
        s.stop()
    }

    @Test
    fun `live reads again after the gate hides and shows the same game`() = runTest {
        mode = OcrMode.LIVE
        val s = session()
        s.onSessionStarted(); runCurrent()
        assertEquals(1, ocrs())
        hidden = true; focused = null; s.onAway()
        advanceTimeBy(9000); runCurrent()
        assertEquals(1, ocrs())
        hidden = false; focused = "com.game"
        advanceTimeBy(1000); runCurrent()
        assertTrue(ocrs() >= 2)
        s.stop()
    }

    @Test
    fun `every real pass reports the captured frame and package, fake ones do not`() = runTest {
        val seen = mutableListOf<Pair<Bitmap, String?>>()
        val s = session(onCaptured = { b, p -> seen += b to p })
        s.onHotkey(); advanceUntilIdle()
        mode = OcrMode.LIVE
        s.onSessionStarted(); runCurrent()
        assertEquals(2, seen.size)
        assertSame(frame, seen[0].first)
        assertEquals("com.game", seen[0].second)
        s.debugFakePass { frame to emptyList() }; runCurrent()
        assertEquals(2, seen.size)
        s.stop()
    }

    @Test
    fun `real passes report their lines, empty ones included, fake ones do not`() = runTest {
        val seen = mutableListOf<Triple<Bitmap, List<String>, String?>>()
        var found = listOf(line("はい", 0f))
        val s = session(ocr = OcrEngine { found }, onLines = { b, l, p -> seen += Triple(b, l.map { it.text }, p) })
        s.onHotkey(); advanceUntilIdle()
        assertEquals(1, seen.size)
        assertSame(frame, seen[0].first)
        assertEquals(listOf("はい"), seen[0].second)
        assertEquals("com.game", seen[0].third)
        found = emptyList()
        s.onHotkey(); advanceUntilIdle()
        assertEquals(2, seen.size)
        assertEquals(emptyList<String>(), seen[1].second)
        s.debugFakePass { frame to listOf(line("ふぇいく", 0f)) }; runCurrent()
        assertEquals(2, seen.size)
        s.stop()
    }

    @Test
    fun `a pass dropped before it may show reports no lines`() = runTest {
        val seen = mutableListOf<List<OcrLine>>()
        val s = session(onLines = { _, l, _ -> seen += l })
        active = false
        s.onHotkey(); advanceUntilIdle()
        assertTrue(seen.isEmpty())
    }

    @Test
    fun `live toggled off while a pass is in flight drops its result`() = runTest {
        mode = OcrMode.LIVE
        val gate = CompletableDeferred<Bitmap?>()
        val s = session(capture = { gate.await() })
        s.onSessionStarted(); runCurrent()
        mode = OcrMode.HOTKEY
        s.onSettingsChanged()
        gate.complete(frame); runCurrent()
        assertFalse(log.contains("update"))
    }

    @Test
    fun `live cost log has pass lines and summaries`() = runTest {
        mode = OcrMode.LIVE
        val out = mutableListOf<String>()
        val meter = CostMeter({ out += it }, { 0L }, { currentTime }, { "b" })
        val s = session(cost = meter)
        s.onSessionStarted(); advanceTimeBy(40_000); runCurrent()
        assertTrue(out.toString(), out.any { it.startsWith("cost pass ") })
        assertTrue(out.toString(), out.any { it.startsWith("cost summary ") })
        s.stop()
    }
}

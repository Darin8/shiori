package app.shiori.session

import android.graphics.Bitmap
import app.shiori.ocr.Box
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class LiveGateTest {
    private val frame = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)
    private var level = 10
    private val gate = LiveGate { _, _ -> listOf(ByteArray(4) { level.toByte() }) }

    @Test
    fun `thumbnails within the noise threshold are the same`() {
        val a = listOf(byteArrayOf(10, 10, 10, 10))
        assertTrue(sameThumbs(a, listOf(byteArrayOf(10, 10, 10, 10))))
        assertTrue(sameThumbs(a, listOf(byteArrayOf(10, 10, 10, 11)))) // mean diff 0.25
        assertFalse(sameThumbs(a, listOf(byteArrayOf(11, 11, 10, 10)))) // mean diff 0.5
    }

    @Test
    fun `a different shape is never the same`() {
        val a = listOf(byteArrayOf(1, 2))
        assertFalse(sameThumbs(a, listOf(byteArrayOf(1, 2, 3))))
        assertFalse(sameThumbs(a, a + a))
        assertFalse(sameThumbs(listOf(byteArrayOf()), listOf(byteArrayOf())))
    }

    @Test
    fun `every region must match`() {
        val a = listOf(byteArrayOf(5, 5), byteArrayOf(5, 5))
        assertTrue(sameThumbs(a, listOf(byteArrayOf(5, 5), byteArrayOf(5, 5))))
        assertFalse(sameThumbs(a, listOf(byteArrayOf(5, 5), byteArrayOf(9, 9))))
    }

    @Test
    fun `the first frame is never unchanged`() {
        assertFalse(gate.unchanged(frame, emptyList()))
    }

    @Test
    fun `a committed frame is unchanged next time until the picture moves`() {
        gate.unchanged(frame, emptyList()); gate.commit()
        assertTrue(gate.unchanged(frame, emptyList()))
        level = 40
        assertFalse(gate.unchanged(frame, emptyList()))
    }

    @Test
    fun `a frame that was not committed is compared again`() {
        gate.unchanged(frame, emptyList()); gate.commit()
        level = 40
        assertFalse(gate.unchanged(frame, listOf(Box(0f, 0f, 2f, 2f)))) // seen but never acted on
        assertFalse(gate.unchanged(frame, emptyList()))
    }

    @Test
    fun `reset forgets the baseline`() {
        gate.unchanged(frame, emptyList()); gate.commit()
        gate.reset()
        assertFalse(gate.unchanged(frame, emptyList()))
    }

    @Test
    fun `the pause is a quarter second until ten passes in a row found nothing new`() {
        val pacer = LivePacer()
        repeat(9) { assertEquals(LiveTuning.PAUSE_MS, pacer.after(NO_TEXT)) }
        assertEquals(LiveTuning.IDLE_PAUSE_MS, pacer.after(NO_TEXT))
        assertEquals(LiveTuning.IDLE_PAUSE_MS, pacer.after(NO_TEXT))
        assertEquals(LiveTuning.PAUSE_MS, pacer.after(TEXT))
        repeat(9) { assertEquals(LiveTuning.PAUSE_MS, pacer.after(NO_TEXT)) }
    }
}

private const val TEXT = true
private const val NO_TEXT = false

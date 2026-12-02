package app.shiori.book

import android.view.View
import android.view.View.MeasureSpec
import androidx.test.core.app.ApplicationProvider
import app.shiori.overlay.popupWidth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ReaderCardViewTest {
    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val metrics = context.resources.displayMetrics
    private val popupW = popupWidth(metrics.widthPixels, metrics.density)

    /** Measured the way popupHost does: wrap_content inside a phone-sized frame. */
    private fun measure(v: View) = v.measure(
        MeasureSpec.makeMeasureSpec(1080, MeasureSpec.AT_MOST),
        MeasureSpec.makeMeasureSpec(2220, MeasureSpec.AT_MOST),
    )

    @Test fun noteWrapsItsTextWithinThePopupWidth() {
        val v = ReaderCard.note(context, "No match for 「●８月22日」").view
        measure(v)
        assertTrue("width ${v.measuredWidth}", v.measuredWidth > 0)
        assertTrue("width ${v.measuredWidth} > $popupW", v.measuredWidth <= popupW)
        assertTrue("height ${v.measuredHeight}", v.measuredHeight in 1..(120 * metrics.density).toInt())
    }

    @Test fun translationCardIsExactlyThePopupWidth() {
        val v = TranslationCard(context, "吾輩は猫である。", noModel = true).view
        measure(v)
        assertEquals(popupW, v.measuredWidth)
    }

    @Test fun onlyNotesLetTheClosingTapThrough() {
        assertFalse(swallowsClosingTap(CardKind.Note))
        assertTrue(swallowsClosingTap(CardKind.Popup))
        assertTrue(swallowsClosingTap(CardKind.Translation))
    }
}

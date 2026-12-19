package app.shiori.anki

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Reads the facts from the merged assets, as the app does: the build renames some files on the way there. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class KanjiFactsAssetTest {
    @Test fun theBuiltAppCanOpenTheFacts() {
        val assets = ApplicationProvider.getApplicationContext<Context>().assets
        assertEquals(setOf("宣", "伝"), KanjiFacts { assets.open(KANJI_FACTS_ASSET) }.lookup(listOf("宣", "伝")).keys)
    }
}

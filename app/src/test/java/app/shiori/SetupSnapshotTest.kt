package app.shiori

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.test.core.app.ApplicationProvider
import app.shiori.dict.ui.dictMeta
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import android.os.Looper
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Lays the (Compose) setup screen out at the Nova's 1280x960 (xhdpi) and writes PNGs for eyeballing. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w640dp-h480dp-xhdpi")
class SetupSnapshotTest {
    private fun render(name: String, mode: String, region: Boolean, translate: Boolean = false) {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val frames = File(ctx.getExternalFilesDir(null), "frames").apply { mkdirs() }
        File(frames, "a.png").writeBytes(ByteArray(8))
        ctx.getSharedPreferences("retromine", Context.MODE_PRIVATE).edit()
            .putString("main.mode", "play")
            .putString("ocrMode", mode)
            .putString("last_frame_package", "g.game")
            .apply { if (region) putString("region:g.game", "0.1,0.1,0.9,0.5") else remove("region:g.game") }
            .apply {
                if (translate) putString("translate.serverUrl", "http://192.168.1.20:8080").putString("translate.serverModel", "qwen3-4b")
                else remove("translate.serverUrl").remove("translate.serverModel")
            }
            .commit()
        val a = Robolectric.buildActivity(MainActivity::class.java).create().start().resume().visible().get()
        shadowOf(Looper.getMainLooper()).idle() // let Compose compose and lay out
        val v = a.window.decorView
        v.measure(View.MeasureSpec.makeMeasureSpec(1280, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(960, View.MeasureSpec.EXACTLY))
        v.layout(0, 0, 1280, 960)
        val bmp = Bitmap.createBitmap(1280, 960, Bitmap.Config.ARGB_8888)
        v.draw(Canvas(bmp))
        val dir = File(System.getProperty("popup.out") ?: "build/popup")
        dir.mkdirs()
        File(dir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        assertTrue(File(dir, "$name.png").length() > 1000)
    }

    @Test fun hotkeyMode() = render("setup-v3-hotkey", "hotkey", false)
    @Test fun liveNoRegion() = render("setup-v3-live-noregion", "live", false)
    @Test fun liveWithRegion() = render("setup-v3-live-region", "live", true)
    @Test fun translationConfigured() = render("setup-v3-translate", "hotkey", false, translate = true)

    @Test fun metaIsShortAndWholeWords() {
        assertEquals("Terms 2025-02-11", dictMeta("Terms, 2025.02.11.0"))
        assertEquals("Frequency 2024-10-13", dictMeta("Frequency, 2024-10-13"))
        assertEquals("", dictMeta(null))
        assertTrue(dictMeta("Some Very Long Revision Name 1.2").length <= 24)
    }
}

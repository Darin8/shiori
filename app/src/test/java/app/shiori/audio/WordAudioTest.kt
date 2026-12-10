package app.shiori.audio

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import java.io.IOException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private class FakePack(
    private val byWord: Map<Pair<String, String>, List<AudioClip>> = emptyMap(),
    private val byReading: Map<String, List<AudioClip>> = emptyMap(),
) : AudioPack {
    var closed = false
    override fun clipsFor(expression: String, reading: String) = byWord[expression to reading].orEmpty()
    override fun clipsReadAs(reading: String) = byReading[reading].orEmpty()
    override fun read(clip: AudioClip): ByteArray? = "${clip.source}/${clip.file}".toByteArray()
    override fun close() { closed = true }
}

private class FakePlayer : ClipPlayer {
    val played = ArrayList<String>()
    override fun play(bytes: ByteArray): Boolean { played += String(bytes); return true }
    override fun stop() = Unit
}

class AudioClipChoiceTest {
    @Test fun `source priority decides`() {
        val clips = listOf(AudioClip("forvo", "f.mp3"), AudioClip("jpod", "j.mp3"), AudioClip("nhk16", "n.mp3"))
        assertEquals("nhk16", chooseClip(clips)?.source)
    }

    @Test fun `unknown sources come after the known ones and keep their order`() {
        assertEquals("forvo", chooseClip(listOf(AudioClip("other", "o.mp3"), AudioClip("forvo", "f.mp3")))?.source)
        assertEquals("a", chooseClip(listOf(AudioClip("a", "1"), AudioClip("b", "2")))?.source)
    }

    @Test fun `no clips gives none`() = assertNull(chooseClip(emptyList()))

    @Test fun `a headword match beats a reading-only match`() {
        val pack = FakePack(
            byWord = mapOf(("橋" to "はし") to listOf(AudioClip("forvo", "bridge.mp3"))),
            byReading = mapOf("はし" to listOf(AudioClip("nhk16", "chopsticks.mp3"))),
        )
        assertEquals("bridge.mp3", findClip(pack, "橋", "はし")?.file)
    }

    @Test fun `a kana word falls back to a reading-only match`() {
        val pack = FakePack(byReading = mapOf("はし" to listOf(AudioClip("nhk16", "chopsticks.mp3"))))
        assertEquals("chopsticks.mp3", findClip(pack, "はし", "はし")?.file)
        assertNull(findClip(pack, "はた", "はた"))
    }

    @Test fun `a kanji word never takes a homophone's clip`() {
        val pack = FakePack(byReading = mapOf("はし" to listOf(AudioClip("nhk16", "chopsticks.mp3"))))
        assertNull(findClip(pack, "端", "はし"))
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WordAudioTest {
    private val ctx = ApplicationProvider.getApplicationContext<Context>()
    private val prefs = ctx.getSharedPreferences("word-audio-test", Context.MODE_PRIVATE)
    private val dispatcher = UnconfinedTestDispatcher()
    private val player = FakePlayer()
    private val pack = FakePack(byWord = mapOf(("橋" to "はし") to listOf(AudioClip("nhk16", "dir/bridge.opus"))))
    private var opens = 0
    private var failOpen = false

    @Before fun setUp() = prefs.edit().clear().apply()

    @After fun tearDown() = prefs.edit().clear().apply()

    private fun audio() = WordAudio(
        prefs, ctx.contentResolver, player,
        openPack = { if (failOpen) throw IOException("gone") else pack.also { opens++ } },
        io = dispatcher, main = dispatcher,
    )

    private fun saved() = prefs.edit().putString("audio.packUri", "content://x/pack").putString("audio.packName", "android.db").apply()

    @Test fun `unset by default and without clips`() = runTest {
        val a = audio()
        assertEquals(PackState.Unset, a.state.value)
        assertFalse(a.hasClip("橋", "はし"))
        assertFalse(a.play("橋", "はし"))
        assertEquals(0, opens)
    }

    @Test fun `a saved pack is ready, opened once on first use`() = runTest {
        saved()
        val a = audio()
        assertEquals(PackState.Ready("android.db"), a.state.value)
        assertEquals(0, opens)
        assertTrue(a.hasClip("橋", "はし"))
        assertFalse(a.hasClip("猫", "ねこ"))
        assertEquals(1, opens)
    }

    @Test fun `play sends the clip bytes to the player`() = runTest {
        saved()
        assertTrue(audio().play("橋", "はし"))
        assertEquals(listOf("nhk16/dir/bridge.opus"), player.played)
    }

    @Test fun `a pack that can't be opened is reported and hides the button`() = runTest {
        saved()
        failOpen = true
        val a = audio()
        assertFalse(a.hasClip("橋", "はし"))
        assertEquals(PackState.Unreadable("android.db", "gone"), a.state.value)
    }

    @Test fun `export writes the clip under its own extension`() {
        saved()
        val dir = java.io.File(ctx.cacheDir, "audio-test")
        val file = audio().exportClip("橋", "はし", dir)!!
        try {
            assertTrue(file.name.endsWith(".opus"))
            assertArrayEquals("nhk16/dir/bridge.opus".toByteArray(), file.readBytes())
            assertNull(audio().exportClip("猫", "ねこ", dir))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun `clear closes the pack and forgets it`() = runTest {
        saved()
        val a = audio()
        assertTrue(a.hasClip("橋", "はし"))
        a.clear()
        assertTrue(pack.closed)
        assertEquals(PackState.Unset, a.state.value)
        assertNull(prefs.getString("audio.packUri", null))
        assertFalse(a.hasClip("橋", "はし"))
    }
}

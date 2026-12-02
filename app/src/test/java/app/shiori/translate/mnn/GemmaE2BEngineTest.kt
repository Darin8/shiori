package app.shiori.translate.mnn

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.shiori.translate.EngineKind
import app.shiori.translate.LanguagePair
import app.shiori.translate.ModelPack
import app.shiori.translate.TranslationRequest
import app.shiori.translate.TranslationService
import app.shiori.translate.TranslationSettings
import app.shiori.translate.Translator
import java.io.File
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class GemmaE2BEngineTest {
    @get:Rule val tmp = TemporaryFolder()

    private val jaEn = LanguagePair("ja", "en")

    private class Fake(override val id: String) : Translator {
        override val displayName = id
        override val kind = EngineKind.LOCAL_LLM
        override fun isAvailable() = true
        override fun supports(pair: LanguagePair) = true
        override suspend fun translate(request: TranslationRequest) = "[$id]"
    }

    @Test fun `engine order is Gemma, Hy-MT2, Firefox Translations, then the server`() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        assertEquals(listOf("gemma4e2b", "hymt2", "bergamot"), TranslationSettings().engines(ctx).map { it.id })
        assertEquals(
            listOf("gemma4e2b", "hymt2", "bergamot", "server"),
            TranslationSettings(serverUrl = "http://x", serverModel = "m").engines(ctx).map { it.id },
        )
    }

    @Test fun `Gemma is used only when installed and supported`() = runTest {
        val pack = ModelPack(GemmaE2BEngine.KEY, File(tmp.root, "gemma"), GemmaE2BEngine.FILES)
        var deviceOk = true
        val gemma = GemmaE2BEngine(pack, { deviceOk }) { error("no engine in this test") }
        val next = Fake("next")
        val service = TranslationService(listOf(gemma, next))

        assertFalse(gemma.isAvailable())
        assertEquals(listOf("next"), service.available(jaEn).map { it.id })
        assertEquals("next", service.translate(TranslationRequest("猫", jaEn)).engineId)

        pack.dir.mkdirs()
        File(pack.dir, ModelPack.SENTINEL).writeText(pack.aggregateSha256)
        assertTrue(gemma.isAvailable())
        assertEquals(listOf("gemma4e2b", "next"), service.available(jaEn).map { it.id })

        deviceOk = false
        assertFalse(gemma.isAvailable())
        assertEquals(listOf("next"), service.available(jaEn).map { it.id })
    }

    @Test fun `Gemma supports Japanese to the offered targets only`() {
        val gemma = GemmaE2BEngine(ModelPack("k", tmp.root, emptyList()), { true }) { error("unused") }
        listOf("en", "zh", "zh-Hans", "ko", "es", "fr", "de").forEach { assertTrue(it, gemma.supports(LanguagePair("ja", it))) }
        assertFalse(gemma.supports(LanguagePair("en", "ja")))
        assertFalse(gemma.supports(LanguagePair("ja", "ru")))
    }

    @Test fun `pack lists the pinned Hugging Face files and their sizes`() {
        val files = GemmaE2BEngine.FILES
        assertEquals(
            setOf(
                "config.json", "llm_config.json", "llm.mnn", "llm.mnn.weight", "ple_embeddings_int4.bin",
                "tokenizer.mtok",
            ),
            files.map { it.name }.toSet(),
        )
        assertEquals(6, files.size)
        files.forEach {
            assertTrue(it.url, it.url.startsWith("https://huggingface.co/taobao-mnn/gemma-4-E2B-it-MNN/resolve/ce18884f154ce405545f1acda5c5c8fdd9c1280c/"))
            assertTrue(it.url.endsWith("/" + it.name))
            assertFalse(it.gzip)
            assertEquals(64, it.sha256.length)
        }
        assertEquals(2_916_828_296L, files.sumOf { it.size })
        assertEquals(2_916_828_296L, ModelPack(GemmaE2BEngine.KEY, tmp.root, files).size)
    }
}

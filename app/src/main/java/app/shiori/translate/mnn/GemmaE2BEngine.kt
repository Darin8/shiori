package app.shiori.translate.mnn

import android.content.Context
import app.shiori.translate.EngineKind
import app.shiori.translate.LanguagePair
import app.shiori.translate.ModelFile
import app.shiori.translate.ModelPack
import app.shiori.translate.TranslationException
import app.shiori.translate.TranslationRequest
import app.shiori.translate.Translator
import app.shiori.translate.bergamot.BergamotEngine
import java.io.File

/**
 * Google Gemma 4 E2B Instruct (Apache-2.0), run on the phone with MNN. PlayTranslate rates it its best offline
 * engine: about 1 s a sentence on a Snapdragon 8 Gen 2, ~3.3 GB resident, and better than Hy-MT2 at keeping the
 * subject of a short line. Only offered once downloaded, on an ARM device with at least [TOTAL_RAM_FLOOR] of RAM.
 * Uses the reader's context ([TranslationRequest.context]) when there is one.
 */
class GemmaE2BEngine(
    private val pack: ModelPack,
    private val deviceOk: () -> Boolean,
    private val engine: () -> MnnTranslator,
) : Translator {
    override val id = ID
    override val displayName = DISPLAY_NAME
    override val kind = EngineKind.LOCAL_LLM

    override fun isAvailable() = deviceOk() && pack.isInstalled()

    override fun supports(pair: LanguagePair) =
        pair.source == SOURCE && pair.target.substringBefore('-') in TARGETS

    override suspend fun translate(request: TranslationRequest): String {
        if (!pack.isInstalled()) throw TranslationException("$DISPLAY_NAME is not downloaded")
        val raw = engine().translate(
            KEY, GemmaChatTemplate.prompt(request.text, request.pair.target, request.context),
            pack.dir.absolutePath, AVAIL_MEM_FLOOR, request.text.length, request.context.trim().length,
        )
        return GemmaOutput.check(raw, request.text)
    }

    companion object {
        const val ID = "gemma4e2b"
        const val KEY = "gemma-4-e2b"
        const val DISPLAY_NAME = "Gemma 4 E2B"
        private const val SOURCE = "ja"
        /** Gemma 4 is multilingual; these are the targets Shiori offers. */
        private val TARGETS = setOf("en", "zh", "ko", "es", "fr", "de")

        /** PlayTranslate's floors: ~3.3 GB resident for the multimodal bundle, so 6 GB in all and 3.5 GB free. */
        const val TOTAL_RAM_FLOOR = 6_000_000_000L
        const val AVAIL_MEM_FLOOR = 3_500_000_000L

        /**
         * MNN conversion by the MNN team (huggingface.co/taobao-mnn/gemma-4-E2B-it-MNN) of google/gemma-4-E2B-it,
         * pinned to one commit so the files can't change under the checksums. The repo also has the multimodal
         * export's vision and audio encoders (`visual.mnn*`, `audio.mnn*`, ~818 MB); they are not downloaded, because
         * `mnn_chat.cpp` sets `is_visual`/`is_audio` false before `load()`, so `Omni::load` never opens them.
         */
        private const val BASE = "https://huggingface.co/taobao-mnn/gemma-4-E2B-it-MNN/resolve/ce18884f154ce405545f1acda5c5c8fdd9c1280c"
        val FILES = listOf(
            ModelFile("config.json", "$BASE/config.json", false, 678, "3b1c8caafa2792a64b81d2ef47d3e6afc1c250b280389e77d0d25628108c87a7"),
            ModelFile("llm_config.json", "$BASE/llm_config.json", false, 1415, "7096f286d274bee7f374b7d06533d5a611f6d678b119fa9542e74e65fd8a5379"),
            ModelFile("llm.mnn", "$BASE/llm.mnn", false, 2276992, "7115ecd7a66332d8a14c9d6467d560baec33c9650174cbb2f0e7641a69999216"),
            ModelFile("tokenizer.mtok", "$BASE/tokenizer.mtok", false, 10068633, "e08a1293e250750949bb1f543edd626cc6cf9f039a2e461958d20f33407d26b9"),
            ModelFile("llm.mnn.weight", "$BASE/llm.mnn.weight", false, 1436474178, "8d4b0fabb015da09a820fab22714f392b9e73f8f2fc7175dea7ef4f581d03881"),
            ModelFile("ple_embeddings_int4.bin", "$BASE/ple_embeddings_int4.bin", false, 1468006400, "c76e660ca418790bde8757099af0144488ece631dcd612245f1e1bf801f9e1e3"),
        )

        fun pack(context: Context) = ModelPack(KEY, File(BergamotEngine.modelsRoot(context), KEY), FILES)

        /** ARM (the native libraries run natively) and enough RAM. */
        fun deviceOk(context: Context) = BergamotEngine.runsNatively() && HyMt2Engine.totalRam(context) >= TOTAL_RAM_FLOOR

        fun create(context: Context): GemmaE2BEngine {
            val app = context.applicationContext
            return GemmaE2BEngine(pack(app), { deviceOk(app) }) { MnnTranslator.getInstance(app) }
        }
    }
}

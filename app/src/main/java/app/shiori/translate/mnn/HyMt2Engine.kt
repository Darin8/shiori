package app.shiori.translate.mnn

import android.app.ActivityManager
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
 * Tencent Hy-MT2 1.8B (Apache-2.0), a translation-specialist LLM, run on the phone with MNN. Slower than Firefox
 * Translations (PlayTranslate measured 0.2-0.9 s per line on an AYN Thor) but more natural. Only offered once
 * downloaded, on an ARM device with at least [TOTAL_RAM_FLOOR] of RAM.
 */
class HyMt2Engine(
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

    /**
     * Sends the plain translation prompt: [TranslationRequest.context] (the book text before the sentence) is
     * deliberately not passed. Measured on a Galaxy Z Fold with HyMtPromptBench (androidTest): with the English or
     * Chinese background prompt, the HY-MT1.5 contextual prompt, or a short context, the subject of 『つまり、棚の中身まで
     * 覚えてない。』 stayed "I" (should be "you"); one sentence improved slightly; twice the model translated the
     * background instead of the sentence (13 s and 41 s, wrong output); and a call took 3.0-3.7 s against ~0.6 s
     * without. No gain on the subject, a runaway risk and ~5x the latency. Re-run HyMtPromptBench if a better model
     * or prompt comes along.
     */
    override suspend fun translate(request: TranslationRequest): String {
        if (!pack.isInstalled()) throw TranslationException("$DISPLAY_NAME is not downloaded")
        return engine().translate(
            KEY, HyMtChatTemplate.prompt(request.text, request.pair.target), pack.dir.absolutePath,
            AVAIL_MEM_FLOOR, request.text.length,
        )
    }

    companion object {
        const val ID = "hymt2"
        const val KEY = "hy-mt2-1.8b"
        const val DISPLAY_NAME = "Hy-MT2 1.8B"
        private const val SOURCE = "ja"
        /** Hy-MT2 covers 33 languages, including every target Shiori offers. */
        private val TARGETS = setOf("en", "zh", "ko", "es", "fr", "de")

        /** PlayTranslate's floors, from its Hunyuan-MT 1.5 measurements (same tensor shapes): ~2.07 GB resident. */
        const val TOTAL_RAM_FLOOR = 5_000_000_000L
        const val AVAIL_MEM_FLOOR = 2_500_000_000L

        /**
         * MNN conversion by starsharp06sharp (huggingface.co/starsharp06sharp/Hy-MT2-1.8B-MNN) of
         * tencent/Hy-MT2-1.8B, 4-bit, pinned to one commit so the files can't change under the checksums. These are
         * the same bytes PlayTranslate ships (all five hashes match its catalog).
         */
        private const val BASE = "https://huggingface.co/starsharp06sharp/Hy-MT2-1.8B-MNN/resolve/1f4534b6623f8c13ec0e12907cb87a967ca907b6"
        val FILES = listOf(
            ModelFile("config.json", "$BASE/config.json", false, 502, "801311d0461dceffb4fe06f71a38b8ffb9616022626109537d3343ecc747619f"),
            ModelFile("llm_config.json", "$BASE/llm_config.json", false, 1233, "b72080d8d0096ab93dfbcb164a2d7ff0ee1716335eac97ef41d61681cb2d7196"),
            ModelFile("llm.mnn", "$BASE/llm.mnn", false, 575192, "e58616348ba5d80d6e2d51913104edaa08c4aea6926ed61ecc72865462f979ce"),
            ModelFile("tokenizer.mtok", "$BASE/tokenizer.mtok", false, 3454710, "c8b146938905b88f5aeff4dac65aeea5f3dc0e3a2f8e0e9f1ae56b405e4a71aa"),
            ModelFile("llm.mnn.weight", "$BASE/llm.mnn.weight", false, 1008538714, "bae6b34bff0234e95c98460649578f7fb6febbca340e72bc99c37a3412fc39f0"),
        )

        fun pack(context: Context) = ModelPack(KEY, File(BergamotEngine.modelsRoot(context), KEY), FILES)

        fun totalRam(context: Context): Long {
            val mi = ActivityManager.MemoryInfo()
            (context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(mi)
            return mi.totalMem
        }

        /** ARM (the native libraries run natively) and enough RAM. */
        fun deviceOk(context: Context) = BergamotEngine.runsNatively() && totalRam(context) >= TOTAL_RAM_FLOOR

        fun create(context: Context): HyMt2Engine {
            val app = context.applicationContext
            return HyMt2Engine(pack(app), { deviceOk(app) }) { MnnTranslator.getInstance(app) }
        }
    }
}

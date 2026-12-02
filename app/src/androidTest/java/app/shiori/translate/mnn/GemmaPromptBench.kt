package app.shiori.translate.mnn

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.shiori.book.ReaderContext
import app.shiori.layout.Sentences
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Measurement, not a test: runs Gemma 4 E2B on the phone over the four sentences of [HyMtPromptBench] (S1-S4) with the
 * plain prompt (what a game gets) and with the reader's context, plus a grammar-breakdown prompt for S2, and logs time
 * and output for each (logcat tag `GemmaBench`, and `files/gemma-bench.tsv` in the app's data dir). It asserts only
 * that every output is non-empty. Needs the Gemma model downloaded in the installed app; skipped otherwise.
 *
 * Run it WITHOUT uninstalling the app (never `connectedAndroidTest`, which uninstalls it afterwards and wipes the
 * books and the models):
 * ```
 * ./gradlew :app:assembleDebug :app:assembleDebugAndroidTest
 * adb install -r app/build/outputs/apk/debug/app-debug.apk
 * adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
 * adb shell am instrument -w -e class app.shiori.translate.mnn.GemmaPromptBench app.retromine.test/androidx.test.runner.AndroidJUnitRunner
 * adb logcat -s GemmaBench          # or: adb shell run-as app.retromine cat files/gemma-bench.tsv
 * ```
 */
@RunWith(AndroidJUnit4::class)
class GemmaPromptBench {
    private class Sentence(val id: String, val paragraph: Int, val marker: String)

    private class Result(val variant: String, val id: String, val ms: Long, val ctxChars: Int, val source: String, val context: String, val output: String)

    private val sentences = listOf(
        Sentence("S1", 12, "つまり"), // In other words, YOU don't remember what's on the shelf.
        Sentence("S2", 12, "でもキミの脳は"), // But your brain assumes (the shelf) is the same as always.
        Sentence("S3", 9, "あー"), // Ah, so it was this one.
        Sentence("S4", 11, "それは"), // That's... true.
    )

    @Test
    fun comparePrompts() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val pack = GemmaE2BEngine.pack(ctx)
        assumeTrue(pack.isInstalled() && GemmaE2BEngine.deviceOk(ctx))
        val translator = MnnTranslator.getInstance(ctx)
        val path = pack.dir.absolutePath

        suspend fun gen(p: MnnPrompt, maxNewTokens: Int = 256) =
            translator.generate(p.system, p.user, path, GemmaE2BEngine.AVAIL_MEM_FLOOR, p.eos, maxNewTokens)

        val results = mutableListOf<Result>()
        fun record(variant: String, id: String, ms: Long, ctxChars: Int, source: String, context: String, output: String) {
            results += Result(variant, id, ms, ctxChars, source, context, output)
            val head = "$variant | $id | $ms ms | ctx=$ctxChars | "
            val chunks = output.chunked(3000).ifEmpty { listOf("") }
            chunks.forEachIndexed { i, c -> Log.i(TAG, (if (i == 0) head else "$variant | $id | (cont. ${i + 1}) | ") + c) }
        }

        runBlocking {
            gen(GemmaChatTemplate.prompt("今日は天気がいい。", "en")) // warm-up: loads the model, excluded from timings
            for (s in sentences) {
                val (sentence, context) = build(s)
                val (plain, plainMs) = gen(GemmaChatTemplate.prompt(sentence, "en"))
                record("plain", s.id, plainMs, 0, sentence, "", plain)
                val (withCtx, ctxMs) = gen(GemmaChatTemplate.prompt(sentence, "en", context))
                record("context", s.id, ctxMs, context.length, sentence, context, withCtx)
                if (s.id == "S2") {
                    val (grammar, grammarMs) = gen(
                        MnnPrompt(
                            GemmaChatTemplate.systemEnvelope("You are a helpful Japanese teacher."),
                            GemmaChatTemplate.userEnvelope("$GRAMMAR_PROMPT\n\n$sentence"),
                            GemmaChatTemplate.EOS,
                        ),
                        maxNewTokens = 768,
                    )
                    record("grammar", s.id, grammarMs, 0, sentence, "", grammar)
                }
            }
        }
        File(ctx.filesDir, "gemma-bench.tsv").writeText(
            "variant\tid\tms\tctxChars\tsource\tcontext\toutput\n" + results.joinToString("\n") { r ->
                listOf(r.variant, r.id, r.ms.toString(), r.ctxChars.toString(), r.source, r.context, r.output).joinToString("\t") { tsv(it) }
            } + "\n",
            Charsets.UTF_8,
        )
        assertTrue(results.all { it.output.isNotBlank() })
    }

    /** The sentence and the context, as the reader computes them: the page sends up to 400 chars of earlier blocks. */
    private fun build(s: Sentence): Pair<String, String> {
        val passage = HyMtPromptBench.PASSAGE
        val paragraph = passage[s.paragraph]
        val before = passage.take(s.paragraph).joinToString("\n").takeLast(400)
        val range = Sentences.rangeAround(paragraph, paragraph.indexOf(s.marker))
        val sentence = paragraph.substring(range.first, range.last + 1).trim()
        return sentence to ReaderContext.forSentence(before, paragraph, range.first)
    }

    private fun tsv(s: String) = s.replace("\t", " ").replace("\r", "").replace("\n", "\\n")

    private companion object {
        const val TAG = "GemmaBench"

        const val GRAMMAR_PROMPT = "Break this Japanese sentence down into its grammar points, in the order they appear. " +
            "For each one, quote the part of the sentence it covers, then explain in one or two lines what it does there. " +
            "Answer in English, plain text."
    }
}

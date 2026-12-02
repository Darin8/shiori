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
 * Measurement, not a test: runs Hy-MT2 on the phone with several prompt styles (plain, background information in
 * English / Chinese, HY-MT1.5's contextual template, a shortened context, the whole passage) over four sentences from
 * a book, and logs time and output for each (logcat tag `HyMtBench`, and `files/hymt-bench.tsv` in the app's data dir).
 * It asserts only that every output is non-empty. Needs the Hy-MT2 model downloaded in the installed app (it reads
 * the app's own model files); it is skipped otherwise.
 *
 * Run it WITHOUT uninstalling the app (never `connectedAndroidTest`, which uninstalls it afterwards and wipes the
 * books and the model):
 * ```
 * ./gradlew :app:assembleDebug :app:assembleDebugAndroidTest
 * adb install -r app/build/outputs/apk/debug/app-debug.apk
 * adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
 * adb shell am instrument -w -e class app.shiori.translate.mnn.HyMtPromptBench app.retromine.test/androidx.test.runner.AndroidJUnitRunner
 * adb logcat -s HyMtBench          # or: adb shell run-as app.retromine cat files/hymt-bench.tsv
 * ```
 */
@RunWith(AndroidJUnit4::class)
class HyMtPromptBench {
    private class Sentence(val id: String, val paragraph: Int, val marker: String, val meaning: String)

    private class Result(val variant: String, val id: String, val ms: Long, val ctxChars: Int, val source: String, val context: String, val output: String)

    private val sentences = listOf(
        Sentence("S1", 12, "つまり", "In other words, YOU don't remember what's on the shelf."),
        Sentence("S2", 12, "でもキミの脳は", "But your brain assumes (the shelf) is the same as always."),
        Sentence("S3", 9, "あー", "Ah, so it was this one."),
        Sentence("S4", 11, "それは", "That's... true."),
    )

    @Test
    fun comparePromptStyles() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val pack = HyMt2Engine.pack(ctx)
        assumeTrue(pack.isInstalled() && HyMt2Engine.deviceOk(ctx))
        val translator = MnnTranslator.getInstance(ctx)
        val path = pack.dir.absolutePath

        suspend fun gen(p: Pair<String, String>) = translator.generate(p.first, p.second, path, HyMt2Engine.AVAIL_MEM_FLOOR)

        val results = mutableListOf<Result>()
        runBlocking {
            gen(HyMtChatTemplate.split("今日は天気がいい。", "en")) // warm-up: loads the model, excluded from timings
            for (s in sentences) {
                val (sentence, context) = build(s)
                val short = lastPieces(context, 2)
                val variants = listOf(
                    Triple("plain", HyMtChatTemplate.split(sentence, "en"), 0),
                    Triple("bg-en", HyMtChatTemplate.split(sentence, "en", context), context.length),
                    Triple("bg-zh", bgZh(context, sentence), context.length),
                    Triple("ctx15-zh", ctx15Zh(context, sentence), context.length),
                    Triple("bg-en-short", HyMtChatTemplate.split(sentence, "en", short), short.length),
                    Triple("whole-plain", HyMtChatTemplate.split(context + "\n" + sentence, "en"), context.length),
                )
                for ((name, prompt, ctxChars) in variants) {
                    val (out, ms) = gen(prompt)
                    val r = Result(name, s.id, ms, ctxChars, sentence, if (name == "plain") "" else context, out)
                    results += r
                    Log.i(TAG, "${r.variant} | ${r.id} | ${r.ms} | ${r.ctxChars} | ${r.output}".take(3400))
                }
            }
        }
        File(ctx.filesDir, "hymt-bench.tsv").writeText(
            ("variant\tid\tms\tctxChars\tsource\tcontext\toutput\n" + results.joinToString("\n") { r ->
                listOf(r.variant, r.id, r.ms.toString(), r.ctxChars.toString(), r.source, r.context, r.output).joinToString("\t") { tsv(it) }
            } + "\n"),
            Charsets.UTF_8,
        )
        assertTrue(results.all { it.output.isNotBlank() })
    }

    /** The sentence and the context, as the reader computes them: the page sends up to 400 chars of earlier blocks. */
    private fun build(s: Sentence): Pair<String, String> {
        val paragraph = PASSAGE[s.paragraph]
        val before = PASSAGE.take(s.paragraph).joinToString("\n").takeLast(400)
        val range = Sentences.rangeAround(paragraph, paragraph.indexOf(s.marker))
        val sentence = paragraph.substring(range.first, range.last + 1).trim()
        return sentence to ReaderContext.forSentence(before, paragraph, range.first)
    }

    private fun bgZh(context: String, sentence: String) =
        (HyMtChatTemplate.BOS + HyMtChatTemplate.USER) to
            ("【背景信息】\n" + context + "\n\n请结合背景信息将以下文本翻译为英语。\n\n【待翻译文本】\n" + sentence + HyMtChatTemplate.ASSISTANT)

    private fun ctx15Zh(context: String, sentence: String) =
        (HyMtChatTemplate.BOS + HyMtChatTemplate.USER) to
            (context + "\n参考上面的信息，把下面的文本翻译成英语，注意不需要翻译上文，也不要额外解释：\n" + sentence + HyMtChatTemplate.ASSISTANT)

    /** The last [n] sentences or lines of [context] (sentence ends 。！？…」』 and line breaks), joined by "\n". */
    private fun lastPieces(context: String, n: Int): String {
        val enders = "。！？…」』"
        val pieces = mutableListOf<String>()
        val cur = StringBuilder()
        for ((i, c) in context.withIndex()) {
            if (c == '\n') {
                pieces += cur.toString(); cur.clear(); continue
            }
            cur.append(c)
            if (c in enders && (i + 1 >= context.length || context[i + 1] !in enders)) {
                pieces += cur.toString(); cur.clear()
            }
        }
        pieces += cur.toString()
        return pieces.filter { it.isNotBlank() }.takeLast(n).joinToString("\n")
    }

    private fun tsv(s: String) = s.replace("\t", " ").replace("\r", "").replace("\n", "\n")

    internal companion object {
        const val TAG = "HyMtBench"

        val PASSAGE = listOf(
            "『うん。だからだよ』",
            "謎めいた言葉を読売先輩は返してきたっけ。",
            "『は？』",
            "『いま、後輩君が言ったとおり。覚えちゃってるから変えるんだ』",
            "『どういうことですか？』",
            "『正確に言うと、覚えてると思いこんでるから、かな。人間ってのはね、見ていても細かいところまで実は覚えていない。後輩君、この本棚のココ、何の本が入っていたか覚えてる？』",
            "そう言って、文庫の棚の一角をつんつんと叩いた。どうやら売れたばかりらしく、一冊分のスペースが空いている。ラノベのコーナーだから何度も見ているはずなのに、俺はその場所にあったはずの本を思い出すことができなかった。",
            "『正解はコレ』",
            "補充で入ってきた文庫の一冊を掲げて表紙を見せてきた。レーベルの中でも売れてるほうに入る一冊だ。イマドキにしては珍しい短編が得意な作家の一冊だった。もちろん俺も読んだことがあるし、言われてみれば空いているスペースの左右は同じ作家の本が並んでいるのだから気づいてもよかったはずだ。シリーズ物ではなかったとはいえ。",
            "『あー、コレでしたか』",
            "『でもキミは今、ココの棚を見て、いつもと違うな、とは思わなかったでしょ？』",
            "『それは……たしかに』",
            "『つまり、棚の中身まで覚えてない。でもキミの脳は、いつもどおりと思っちゃってるわけだよね。人間も動物だからね。動物って、異常なしと感じると注意力を落としちゃうものなんだ』",
        )
    }
}

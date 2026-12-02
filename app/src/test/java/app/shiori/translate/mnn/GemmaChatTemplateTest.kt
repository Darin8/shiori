package app.shiori.translate.mnn

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GemmaChatTemplateTest {
    private val src = "でもキミの脳は、いつもどおりと思っちゃってるわけだよね。"
    private val ctx = "『でもキミは今、ココの棚を見て、いつもと違うな、とは思わなかったでしょ？』"

    @Test fun `system part is PlayTranslate's default system prompt in the Gemma 4 envelope`() {
        assertEquals(
            "<bos><|turn>system\n" +
                "You are a professional Japanese (ja) to English (en) translator. " +
                "Your goal is to accurately convey the meaning and nuances of the original Japanese text " +
                "while adhering to English grammar, vocabulary, and cultural sensitivities.\n\n" +
                "Produce only the English translation, without any additional explanations or commentary.<turn|>\n",
            GemmaChatTemplate.systemBlock("ja", "en"),
        )
    }

    @Test fun `user part without context is PlayTranslate's default translation prompt`() {
        assertEquals(
            "<|turn>user\nPlease translate the following Japanese text into English:\n\n$src<turn|>\n<|turn>model\n",
            GemmaChatTemplate.userBlock(src, "ja", "en"),
        )
        assertEquals(GemmaChatTemplate.userBlock(src, "ja", "en"), GemmaChatTemplate.userBlock(src, "ja", "en", "  \n"))
    }

    @Test fun `user part with context puts the reference block before the instruction`() {
        val user = GemmaChatTemplate.userBlock(src, "ja", "en", "  $ctx\n")
        assertEquals(
            "<|turn>user\nText that comes before, for reference only (do not translate it):\n$ctx\n\n" +
                "Please translate the following Japanese text into English:\n\n$src<turn|>\n<|turn>model\n",
            user,
        )
        println(
            "GEMMA SYSTEM:\n" + GemmaChatTemplate.systemBlock("ja", "en") + "\nGEMMA USER (plain):\n" +
                GemmaChatTemplate.userBlock(src, "ja", "en") + "\nGEMMA USER (context):\n" + user,
        )
    }

    @Test fun `the cached system part does not change with the context`() {
        val plain = GemmaChatTemplate.prompt(src, "en")
        val withCtx = GemmaChatTemplate.prompt(src, "en", ctx)
        assertEquals(plain.system, withCtx.system)
        assertEquals("<turn|>", plain.eos)
        assertEquals("<turn|>", GemmaChatTemplate.EOS)
    }

    @Test fun `language names follow the target`() {
        assertTrue(GemmaChatTemplate.systemPrompt("ja", "zh").contains("Japanese (ja) to Chinese (zh) translator"))
        assertTrue(GemmaChatTemplate.userMessage("猫", "ja", "de").contains("into German:"))
        assertTrue(GemmaChatTemplate.userMessage("猫", "ja", "ko").contains("into Korean:"))
    }

    @Test fun `free-form envelopes match the translation ones`() {
        assertEquals("<bos><|turn>system\nS<turn|>\n", GemmaChatTemplate.systemEnvelope("S"))
        assertEquals("<|turn>user\nU<turn|>\n<|turn>model\n", GemmaChatTemplate.userEnvelope("U"))
    }
}

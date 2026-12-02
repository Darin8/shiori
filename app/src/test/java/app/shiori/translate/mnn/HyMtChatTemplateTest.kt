package app.shiori.translate.mnn

import org.junit.Assert.assertEquals
import org.junit.Test

class HyMtChatTemplateTest {
    private val bos = "<｜hy_begin▁of▁sentence｜>"
    private val user = "<｜hy_User｜>"
    private val assistant = "<｜hy_Assistant｜>"

    @Test fun `plain prompt is unchanged`() {
        val (system, per) = HyMtChatTemplate.split("猫", "en")
        assertEquals(
            bos + user + "Translate the following text into English. " +
                "Note that you should only output the translated result without any additional explanation:\n\n",
            system,
        )
        assertEquals("猫$assistant", per)
        assertEquals(system, HyMtChatTemplate.systemBlock("en"))
        assertEquals(per, HyMtChatTemplate.userBlock("猫"))
        assertEquals(HyMtChatTemplate.split("猫", "en"), HyMtChatTemplate.split("猫", "en", "  "))
    }

    @Test fun `context prompt is the model card's background-information prompt`() {
        val ctx = "『でもキミは今、ココの棚を見て、いつもと違うな、とは思わなかったでしょ？』"
        val src = "でもキミの脳は、いつもどおりと思っちゃってるわけだよね。"
        val (system, per) = HyMtChatTemplate.split(src, "en", ctx)
        assertEquals(bos + user + "[Background Information]\n", system)
        assertEquals(
            ctx + "\n\nPlease translate the following text into English, taking the provided background information " +
                "into consideration.\n\n[Source Text]\n" + src + assistant,
            per,
        )
        val full = system + per
        println("HYMT2 CONTEXT PROMPT:\n$full")
        assertEquals(
            "<｜hy_begin▁of▁sentence｜><｜hy_User｜>[Background Information]\n" +
                "『でもキミは今、ココの棚を見て、いつもと違うな、とは思わなかったでしょ？』\n\n" +
                "Please translate the following text into English, taking the provided background information into consideration.\n\n" +
                "[Source Text]\nでもキミの脳は、いつもどおりと思っちゃってるわけだよね。<｜hy_Assistant｜>",
            full,
        )
    }

    @Test fun `context prompt uses the full target language name`() {
        assertEquals(true, HyMtChatTemplate.split("猫", "zh-Hans", "文").second.contains("into Simplified Chinese,"))
    }
}

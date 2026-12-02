// Adapted from PlayTranslate (github.com/dominostars/playtranslate, commit 8129740, GPL-3.0):
// translation/hymt/HyMtChatTemplate.kt (translation prompt only).
package app.shiori.translate.mnn

import app.shiori.translate.TranslationPrompt

/**
 * Tencent Hunyuan-MT / Hy-MT2's prompt, as the model card gives it, wrapped in its chat-template markers. The MNN
 * engine runs with `use_template:false`, so these markers are ours to write.
 *
 * A translation is one user turn. It is split in two only for caching: [systemBlock] (the instruction, the same for
 * every line into one language) stays in the KV cache, and only [userBlock] (the line itself) is decoded per call.
 * The model can't see the split.
 *
 * The markers use full-width `｜` (U+FF5C) and `▁` (U+2581), not ASCII; they must match the tokenizer's special
 * tokens byte for byte. Generation stops at `<｜hy_place▁holder▁no▁2｜>`, which MNN reads from `llm_config.json`.
 *
 * No context or glossary: the model was trained on this fixed prompt, and PlayTranslate keeps context off its
 * on-device tiers (it also makes every call re-read the instruction).
 */
object HyMtChatTemplate {
    private const val BOS = "<｜hy_begin▁of▁sentence｜>"
    private const val USER = "<｜hy_User｜>"
    private const val ASSISTANT = "<｜hy_Assistant｜>"
    const val EOS = "<｜hy_place▁holder▁no▁2｜>"

    fun systemBlock(target: String): String =
        BOS + USER +
            "Translate the following text into ${TranslationPrompt.languageName(target)}. " +
            "Note that you should only output the translated result without any additional explanation:\n\n"

    fun userBlock(text: String): String = text + ASSISTANT
}

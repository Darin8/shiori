// Adapted from PlayTranslate (github.com/dominostars/playtranslate, commit 8129740, GPL-3.0):
// translation/gemma/GemmaE2BChatTemplate.kt (the Gemma 4 envelope) and translation/llm/LlmPromptTemplates.kt
// (DEFAULT_SYSTEM, DEFAULT_TRANSLATION, the language naming), with the user-editable overrides left out.
package app.shiori.translate.mnn

import java.util.Locale

/**
 * Gemma 4's chat envelope and the translation prompt PlayTranslate sends it. The MNN engine runs with
 * `use_template:false`, so the markers are ours to write. Gemma 4 names the role inside the opening marker:
 *
 * `<bos><|turn>system\n{system}<turn|>\n<|turn>user\n{user}<turn|>\n<|turn>model\n`
 *
 * Generation ends at `<turn|>` ([EOS], which `llm_config.json` also names). The system turn is the part MNN keeps in
 * its KV cache ([MnnPrompt.system]); it depends only on the target language, so it stays constant between sentences.
 * The user turn is decoded per call.
 *
 * Unlike PlayTranslate, which passes no context on the phone, the reader's context (the book text before the
 * sentence) goes into the user turn, ahead of the instruction, worded as for the server LLM
 * ([app.shiori.translate.TranslationPrompt]): reference only, not to be translated. A game sends none and gets
 * PlayTranslate's prompt exactly.
 */
object GemmaChatTemplate {
    internal const val BOS = "<bos>"
    internal const val TURN_SYSTEM = "<|turn>system\n"
    internal const val TURN_USER = "<|turn>user\n"
    internal const val TURN_MODEL = "<|turn>model\n"
    const val EOS = "<turn|>"

    /** PlayTranslate's DEFAULT_SYSTEM: persona, then the output instruction. */
    fun systemPrompt(source: String, target: String): String {
        val src = languageDisplayName(source)
        val tgt = languageDisplayName(target)
        return "You are a professional $src (${code(source)}) to $tgt (${code(target)}) translator. " +
            "Your goal is to accurately convey the meaning and nuances of the original $src text " +
            "while adhering to $tgt grammar, vocabulary, and cultural sensitivities.\n\n" +
            "Produce only the $tgt translation, without any additional explanations or commentary."
    }

    /** PlayTranslate's DEFAULT_TRANSLATION, with [context] (when not blank) in the place of its `{context}` token. */
    fun userMessage(text: String, source: String, target: String, context: String = ""): String =
        contextBlock(context) +
            "Please translate the following ${languageDisplayName(source)} text into ${languageDisplayName(target)}:\n\n$text"

    /** The reader's context as a reference block, or "" when there is none. */
    private fun contextBlock(context: String): String =
        if (context.isBlank()) ""
        else "Text that comes before, for reference only (do not translate it):\n${context.trim()}\n\n"

    /** `<bos><|turn>system\n{content}<turn|>\n`: [content] as the system turn. */
    fun systemEnvelope(content: String): String = "$BOS$TURN_SYSTEM$content$EOS\n"

    /** `<|turn>user\n{content}<turn|>\n<|turn>model\n`: [content] as the user turn plus the model's open turn. */
    fun userEnvelope(content: String): String = "$TURN_USER$content$EOS\n$TURN_MODEL"

    fun systemBlock(source: String, target: String): String = systemEnvelope(systemPrompt(source, target))

    fun userBlock(text: String, source: String, target: String, context: String = ""): String =
        userEnvelope(userMessage(text, source, target, context))

    fun prompt(text: String, target: String, context: String = "", source: String = "ja"): MnnPrompt =
        MnnPrompt(systemBlock(source, target), userBlock(text, source, target, context), EOS)

    private fun code(lang: String) = lang.lowercase(Locale.ROOT)

    /** PlayTranslate's `languageDisplayName`: the English name of the language ("Japanese", "Chinese"). */
    internal fun languageDisplayName(code: String): String =
        Locale.forLanguageTag(code.lowercase(Locale.ROOT)).getDisplayLanguage(Locale.ENGLISH).ifBlank { code }
}

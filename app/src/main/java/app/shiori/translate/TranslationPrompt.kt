package app.shiori.translate

enum class PromptStyle {
    /** Instruction-tuned general models (Qwen, Gemma): system prompt + context + glossary. */
    GENERAL,
    /** Dedicated MT models (Hunyuan-MT / Hy-MT) trained on a fixed single-turn template. */
    MT_MODEL,
}

object TranslationPrompt {
    private val names = mapOf(
        "ja" to "Japanese", "en" to "English", "zh" to "Chinese", "zh-Hans" to "Simplified Chinese",
        "zh-Hant" to "Traditional Chinese", "ko" to "Korean", "fr" to "French", "de" to "German",
        "es" to "Spanish", "pt" to "Portuguese", "it" to "Italian", "ru" to "Russian", "vi" to "Vietnamese",
        "th" to "Thai", "id" to "Indonesian",
    )

    val supportedLanguages: Set<String> get() = names.keys

    fun languageName(code: String) = names[code] ?: names[code.substringBefore('-')] ?: code

    /** How many previous lines to include. Small models get confused by long histories. */
    const val MAX_CONTEXT_LINES = 6

    fun build(request: TranslationRequest, style: PromptStyle): List<ChatMessage> {
        val src = languageName(request.pair.source)
        val tgt = languageName(request.pair.target)
        return when (style) {
            PromptStyle.MT_MODEL -> {
                val user = buildString {
                    val context = request.context.takeLast(MAX_CONTEXT_LINES)
                    if (context.isNotEmpty()) {
                        append(context.joinToString("\n"))
                        append("\nUsing the text above as context, translate the following segment into $tgt, without additional explanation.\n\n")
                    } else {
                        append("Translate the following segment into $tgt, without additional explanation.\n\n")
                    }
                    append(request.text)
                }
                listOf(ChatMessage(ChatMessage.Role.USER, user))
            }
            PromptStyle.GENERAL -> {
                val system = buildString {
                    append("You are a professional $src-to-$tgt translator for games, anime, manga and novels. ")
                    append("Translate naturally, keep the speaker's tone, and keep line breaks. ")
                    append("Output only the translation, with no notes, quotes or romanization.")
                    if (request.glossary.isNotEmpty()) {
                        append("\n\nAlways translate these terms as given:\n")
                        request.glossary.forEach { (k, v) -> append("- $k → $v\n") }
                    }
                }
                val user = buildString {
                    val context = request.context.takeLast(MAX_CONTEXT_LINES)
                    if (context.isNotEmpty()) {
                        append("Previous lines (for context only, do not translate):\n")
                        context.forEach { append("> ").append(it).append('\n') }
                        append('\n')
                    }
                    append("Translate:\n").append(request.text)
                }
                listOf(ChatMessage(ChatMessage.Role.SYSTEM, system), ChatMessage(ChatMessage.Role.USER, user))
            }
        }
    }

    private val thinkBlock = Regex("<think>.*?(</think>|$)", setOf(RegexOption.DOT_MATCHES_ALL))
    private val labelPrefix = Regex("^(translation|translated text|english|output)\\s*[:：]\\s*", RegexOption.IGNORE_CASE)
    private val quotePairs = listOf("\"" to "\"", "“" to "”", "「" to "」", "『" to "』", "'" to "'")

    /** Strips the usual small-model noise: reasoning blocks, "Translation:" labels, wrapping quotes. */
    fun clean(raw: String, source: String): String {
        var s = thinkBlock.replace(raw, "").trim()
        s = labelPrefix.replace(s, "")
        // Drop a trailing "Note: ..." paragraph.
        s = s.split(Regex("\n\\s*\n")).let { parts ->
            if (parts.size > 1 && parts.last().trimStart().startsWith("Note", ignoreCase = true)) parts.dropLast(1) else parts
        }.joinToString("\n\n").trim()
        // Only unwrap quotes the source didn't have.
        for ((open, close) in quotePairs) {
            if (s.length >= 2 && s.startsWith(open) && s.endsWith(close) && !source.trim().startsWith(open)) {
                s = s.substring(open.length, s.length - close.length).trim()
                break
            }
        }
        return s
    }
}

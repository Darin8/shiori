package app.shiori.grammar

import app.shiori.translate.ChatMessage

/** The request that asks a chat model for a sentence's grammar breakdown as JSON. */
object GrammarPrompt {
    fun build(sentence: String, before: String?, language: String): List<ChatMessage> {
        val system = """
            You are a friendly Japanese teacher. A learner is reading lines from a video game and wants to understand how each sentence is put together.

            Break the sentence down the way a good grammar guide does (like Bunpro or Tae Kim's guide). Go through it from start to end and cover every grammar point a learner needs: particles, verb and adjective conjugations, auxiliary verbs and endings, set phrases, and sentence-ending particles. Leave out plain nouns and words that simply mean what the dictionary says, unless they are used in a special way here.

            Write for someone who has finished a beginner textbook:
            - Short sentences and everyday words.
            - When you use a grammar term, say what it means in plain words.
            - Explain what each point does in this sentence, not in general.

            Reply with only a JSON object, no Markdown, in exactly this shape:
            {
              "translation": "a natural translation that keeps the speaker's tone",
              "points": [
                {
                  "text": "the exact characters of the sentence this point covers",
                  "pattern": "the pattern's dictionary form, e.g. 〜てもらう",
                  "meaning": "what it adds here, in a few words",
                  "explanation": "one or two short sentences on how it works here",
                  "level": "its JLPT level, N5 to N1"
                }
              ]
            }

            Copy "text" exactly from the sentence and list the points in the order they appear. Write the translation, meanings and explanations in $language.
        """.trimIndent()
        val user = buildString {
            if (!before.isNullOrBlank()) append("The line before, for context only:\n").append(before.trim()).append("\n\n")
            append("Sentence:\n").append(sentence.trim())
        }
        return listOf(ChatMessage(ChatMessage.Role.SYSTEM, system), ChatMessage(ChatMessage.Role.USER, user))
    }
}

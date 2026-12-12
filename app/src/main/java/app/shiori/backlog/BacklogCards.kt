package app.shiori.backlog

import android.graphics.Bitmap
import app.shiori.anki.AnkiAddFlow
import app.shiori.dict.LookupResult
import app.shiori.layout.Sentences
import java.io.File

/**
 * Adds a word tapped in a backlog line to Anki: the sentence around it, the line's screenshot and its voice clip.
 * [voiceCopy] must give a file of its own, because the add deletes the audio it is given.
 */
class BacklogCards(
    private val anki: AnkiAddFlow,
    private val screenshot: suspend (BacklogEntry) -> Bitmap?,
    private val voiceCopy: suspend (BacklogEntry) -> File?,
) {
    /** False when AnkiDroid refused the card or is unavailable. [charIndex] is where the word starts in the entry's text. */
    suspend fun add(r: LookupResult, entry: BacklogEntry, charIndex: Int): Boolean {
        val range = Sentences.rangeAround(entry.text, charIndex)
        val sentence = if (range.isEmpty()) entry.text else entry.text.substring(range.first, range.last + 1)
        val start = if (range.isEmpty()) charIndex else charIndex - range.first
        return anki.add(r, sentence, start, screenshot(entry), voiceCopy(entry))
    }
}

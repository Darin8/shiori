package app.shiori.backlog.ui

import android.graphics.Bitmap
import app.shiori.anki.KnownWords
import app.shiori.audio.ClipPlayer
import app.shiori.audio.WordAudio
import app.shiori.backlog.BacklogEntry
import app.shiori.backlog.ClipSpan
import app.shiori.capture.DecodedPcm
import app.shiori.dict.LookupResult
import app.shiori.grammar.GrammarResult
import app.shiori.overlay.AddState
import kotlinx.coroutines.flow.StateFlow

/** What the Backlog screen needs from its activity. [lookup] and [hasDictionary] block, so the screen runs them on Dispatchers.IO; the suspend functions are main-safe. */
class BacklogHost(
    val entries: StateFlow<List<BacklogEntry>>,
    val clear: () -> Unit,
    /** The entry's screenshot scaled to at most the given width in px. */
    val screenshot: suspend (BacklogEntry, Int) -> Bitmap?,
    val audioBytes: suspend (BacklogEntry) -> ByteArray?,
    /** The entry's voice clip decoded, for its waveform; null when it has none or it can't be read. */
    val loadClip: suspend (BacklogEntry) -> DecodedPcm?,
    /** The kept sound around the line with the given id, for adjusting its clip; null when it can't be read. */
    val loadSpan: suspend (Long) -> ClipSpan?,
    /** Makes the given sample range of the line's span its voice clip; false when that failed. */
    val saveClip: suspend (id: Long, fromSample: Int, toSample: Int) -> Boolean,
    /** The dictionary entries for the word starting at the index in the text. */
    val lookup: (text: String, index: Int) -> List<LookupResult>,
    /** Whether at least one dictionary is imported and enabled. */
    val hasDictionary: () -> Boolean,
    /** Whether game audio is being recorded, so new lines get a voice clip. */
    val recordsAudio: StateFlow<Boolean>,
    val ankiState: suspend (LookupResult) -> Pair<AddState, String?>,
    /** Adds the word with the entry's sentence, screenshot and voice; the index is where the word starts in the entry's text. */
    val ankiAdd: suspend (LookupResult, BacklogEntry, Int) -> Boolean,
    val audio: WordAudio,
    val known: KnownWords,
    val player: ClipPlayer,
    /** The grammar breakdown of a line, with the line before it as context; [fresh] asks again instead of reusing the kept one. */
    val explainGrammar: suspend (sentence: String, before: String?, fresh: Boolean) -> GrammarResult,
    val openTranslationSettings: () -> Unit,
)

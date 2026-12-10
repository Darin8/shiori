package app.shiori.anki

import android.graphics.Bitmap
import app.shiori.dict.LookupResult
import app.shiori.overlay.AddState
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** What the add flow needs from AnkiDroid. Every function blocks (ContentProvider), so [AnkiAddFlow] calls them off the main thread. */
interface AnkiCardStore {
    fun target(): AnkiTarget
    fun isDuplicate(t: AnkiTarget.Ok, key: String): Boolean
    fun add(t: AnkiTarget.Ok, input: CardInput, frame: Bitmap?): Long?
}

/**
 * The Add-to-Anki flow shared by the reader, the game overlay and the Dictionary tab. All functions are main-safe; the
 * AnkiDroid target is cached until an add fails or [invalidate] is called.
 */
class AnkiAddFlow(
    private val store: AnkiCardStore,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    @Volatile private var targetCache: AnkiTarget? = null

    /** Forget the cached target; the next call asks AnkiDroid again. */
    fun invalidate() {
        targetCache = null
    }

    private fun target(): AnkiTarget = targetCache ?: store.target().also { targetCache = it }

    /** The Add button's state for [r], with a label when AnkiDroid is not ready: its target and a duplicate check. */
    suspend fun state(r: LookupResult): Pair<AddState, String?> = withContext(io) {
        when (val t = target()) {
            is AnkiTarget.Unavailable -> AddState.UNAVAILABLE to t.label
            is AnkiTarget.Ok -> (if (store.isDuplicate(t, r.entry.expression)) AddState.DUPLICATE else AddState.READY) to null
        }
    }

    /**
     * Adds [r] with its [sentence] (the match starts at [matchStart]), an optional [picture] and the game's voice line
     * [sentenceAudio]; false on failure. The audio file is deleted once the card is added or has failed.
     */
    suspend fun add(
        r: LookupResult, sentence: String, matchStart: Int, picture: Bitmap?, sentenceAudio: File? = null,
    ): Boolean = withContext(io) {
        val id = when (val t = target()) {
            is AnkiTarget.Unavailable -> null
            is AnkiTarget.Ok -> store.add(
                t, CardInput(r, sentence, matchStart.coerceAtLeast(0), "", sentenceAudio = sentenceAudio), picture,
            )
        }
        if (id == null) sentenceAudio?.delete()
        if (id == null) invalidate()
        id != null
    }
}

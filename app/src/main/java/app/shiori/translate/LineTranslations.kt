package app.shiori.translate

import android.util.Log
import app.shiori.LOG_TAG
import app.shiori.overlay.LineTranslation
import kotlinx.coroutines.CancellationException

/**
 * Runs [translate] (one of the [TranslationController] calls) and turns the outcome into what the popup shows under the
 * entry: the text, or a failure note. Cancellation passes through.
 */
suspend fun lineTranslation(translate: suspend () -> TranslationResult): LineTranslation = try {
    LineTranslation.Done(translate().text)
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    Log.w(LOG_TAG, "translation failed", e)
    LineTranslation.Failed("Translation unavailable")
}

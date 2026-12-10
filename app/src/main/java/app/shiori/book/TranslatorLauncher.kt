package app.shiori.book

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager

/** A PROCESS_TEXT handler found on the phone. */
data class TextHandler(val packageName: String, val activityName: String)

/** Translator apps tried in this order: Samsung's, then Google Translate. */
internal val PREFERRED_TRANSLATORS = listOf("com.samsung.android.app.interpreter", "com.google.android.apps.translate")

/**
 * The handler to open directly: the first preferred translator package that handles the text, and within it the
 * Samsung translation activity when it is there (else that package's first handler). Null when no preferred app is
 * among [resolved].
 */
internal fun chooseTranslator(resolved: List<TextHandler>, preferred: List<String> = PREFERRED_TRANSLATORS): TextHandler? {
    for (pkg in preferred) {
        val of = resolved.filter { it.packageName == pkg }
        if (of.isEmpty()) continue
        return of.firstOrNull { it.activityName.endsWith(".translation.view.TranslationActivity") } ?: of.first()
    }
    return null
}

enum class TranslatorLaunch { Opened, Chooser, NoTranslator }

/** The PROCESS_TEXT intent for [text]: plain text, read-only (the translator shows it and returns nothing). */
internal fun processTextIntent(text: String): Intent =
    Intent(Intent.ACTION_PROCESS_TEXT)
        .setType("text/plain")
        .putExtra(Intent.EXTRA_PROCESS_TEXT, text)
        .putExtra(Intent.EXTRA_PROCESS_TEXT_READONLY, true)

/**
 * Opens the phone's translator on [text]: Samsung's translator, else Google Translate, else (when some other app
 * handles PROCESS_TEXT) the system chooser. [TranslatorLaunch.NoTranslator] when nothing handles it.
 */
fun openTranslator(context: Context, text: String): TranslatorLaunch {
    val intent = processTextIntent(text)
    val handlers = context.packageManager
        .queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0))
        .mapNotNull { r -> r.activityInfo?.let { TextHandler(it.packageName, it.name) } }
        .filter { it.packageName != context.packageName }
    if (handlers.isEmpty()) return TranslatorLaunch.NoTranslator
    val choice = chooseTranslator(handlers)
    return try {
        if (choice != null) {
            context.startActivity(intent.setClassName(choice.packageName, choice.activityName))
            TranslatorLaunch.Opened
        } else {
            context.startActivity(Intent.createChooser(intent, null))
            TranslatorLaunch.Chooser
        }
    } catch (e: Exception) {
        TranslatorLaunch.NoTranslator
    }
}

/** Puts [text] on the clipboard, labelled "Shiori". */
fun copyToClipboard(context: Context, text: String) {
    (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
        .setPrimaryClip(ClipData.newPlainText("Shiori", text))
}

const val NO_TRANSLATOR_MESSAGE = "No translator app found"

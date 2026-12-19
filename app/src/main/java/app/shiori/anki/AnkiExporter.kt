package app.shiori.anki

import app.shiori.LOG_TAG
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import androidx.core.content.FileProvider
import app.shiori.audio.WordAudio
import com.ichi2.anki.FlashCardsContract
import com.ichi2.anki.api.AddContentApi
import java.io.File
import java.io.IOException

/**
 * Adds cards to AnkiDroid through its API. Every function that touches the API is blocking (it hits a
 * ContentProvider) and must be called off the main thread.
 */
class AnkiExporter(
    private val context: Context,
    private val audio: WordAudio,
    private val kanjiFacts: KanjiFacts,
) : AnkiCardStore, KnownNoteSource {
    private fun packageName(): String? = AddContentApi.getAnkiDroidPackageName(context)

    private fun permitted() = context.checkSelfPermission(PERMISSION) == PackageManager.PERMISSION_GRANTED

    override fun target(): AnkiTarget {
        val installed = packageName() != null
        val permitted = permitted()
        if (!installed || !permitted) return resolveTarget(installed, permitted, emptyMap(), emptyMap()) { emptyList() }
        return try {
            val api = AddContentApi(context)
            resolveTarget(true, true, api.modelList ?: emptyMap(), api.deckList ?: emptyMap()) {
                api.getFieldList(it)?.toList() ?: emptyList()
            }
        } catch (e: Exception) {
            Log.e(LOG_TAG, "AnkiDroid target lookup failed", e)
            AnkiTarget.Unavailable(ANKI_ERROR_LABEL)
        }
    }

    /** Whether a note with this first-field value exists anywhere in the collection (this note type). */
    override fun isDuplicate(t: AnkiTarget.Ok, key: String): Boolean = try {
        AddContentApi(context).findDuplicateNotes(t.modelId, key).isNotEmpty()
    } catch (e: Exception) {
        Log.e(LOG_TAG, "AnkiDroid duplicate check failed", e)
        false
    }

    /**
     * Returns the new note id, or null on failure. Without a [frame] (a word added from the dictionary) there is no
     * picture. The word's audio is added when a pack is set and has a clip, and the [CardInput.sentenceAudio] file when
     * given (deleted afterwards); audio that can't be stored leaves the card without it. When the note type has a
     * [KANJI_INFO_FIELD], it gets the word's kanji with the stories from the user's kanji deck.
     */
    override fun add(t: AnkiTarget.Ok, input: CardInput, frame: Bitmap?): Long? {
        val ankiPackage = packageName() ?: return null
        val dir = File(context.cacheDir, "share")
        val temporary = ArrayList<File>()
        return try {
            val api = AddContentApi(context)
            var card = input
            if (frame != null) {
                dir.mkdirs()
                val file = File(dir, "shiori_${System.currentTimeMillis()}.webp").also { temporary += it }
                file.outputStream().use { frame.compress(Bitmap.CompressFormat.WEBP_LOSSY, 80, it) }
                val returned = addMedia(api, ankiPackage, file, "image") ?: return null
                card = card.copy(pictureFileName = parseMediaFileName(returned) ?: return null)
            }
            val entry = input.result.entry
            audio.exportClip(entry.expression, entry.reading, dir)?.let { clip ->
                temporary += clip
                addMedia(api, ankiPackage, clip, "audio")?.let { card = card.copy(audioTag = soundTag(it)) }
            }
            input.sentenceAudio?.let { voice ->
                temporary += voice
                addMedia(api, ankiPackage, voice, "audio")?.let { card = card.copy(sentenceAudioTag = soundTag(it)) }
            }
            if (KANJI_INFO_FIELD in t.fieldNames) card = card.copy(kanjiInfo = kanjiInfo(entry.expression))
            val fields = buildFields(card, t.fieldNames)
            val values = t.fieldNames.map { fields[it] ?: "" }.toTypedArray()
            api.addNote(t.modelId, t.deckId, values, setOf("yomitan", "retromine"))
        } catch (e: Exception) {
            Log.e(LOG_TAG, "AnkiDroid add failed", e)
            null
        } finally {
            temporary.forEach { it.delete() }
        }
    }

    override fun accessProblem(): String? = ankiAccessProblem(packageName() != null, permitted())

    override fun deckNames(): List<String> = guarded { AddContentApi(context).deckList?.values?.toList() ?: emptyList() }

    override fun fieldNames(): List<String> = guarded {
        val api = AddContentApi(context)
        api.modelList.orEmpty().keys.flatMap { api.getFieldList(it)?.toList() ?: emptyList() }.distinct()
    }

    override fun notes(deck: String): List<AnkiNote> = guarded { notesMatching(deckSearch(deck)) }

    /**
     * The [KANJI_INFO_FIELD] value for [word]. A kanji deck that can't be read leaves out the stories, and unreadable
     * facts leave the field empty: neither stops the card from being added.
     */
    private fun kanjiInfo(word: String): String {
        val kanji = kanjiIn(word)
        if (kanji.isEmpty()) return ""
        val facts = try {
            kanjiFacts.lookup(kanji)
        } catch (e: IOException) {
            Log.e(LOG_TAG, "Kanji facts unreadable", e)
            return ""
        }
        val stories = try {
            kanjiStories(guarded { notesMatching(kanjiStorySearch(kanji)) })
        } catch (e: AnkiReadException) {
            Log.e(LOG_TAG, "Kanji stories unreadable", e)
            emptyMap()
        } catch (e: RuntimeException) {
            // AnkiDroid's provider can rethrow anything here, such as SQLiteException.
            Log.e(LOG_TAG, "Kanji stories unreadable", e)
            emptyMap()
        }
        return kanjiInfoHtml(kanji, facts, stories)
    }

    /** The notes matching the Anki [search]: AnkiDroid's note query takes a search as its selection. */
    private fun notesMatching(search: String): List<AnkiNote> {
        val api = AddContentApi(context)
        val fieldNamesByModel = HashMap<Long, List<String>>()
        val notes = ArrayList<AnkiNote>()
        val cursor = context.contentResolver.query(
            FlashCardsContract.Note.CONTENT_URI, arrayOf(FlashCardsContract.Note.MID, FlashCardsContract.Note.FLDS),
            search, null, null,
        ) ?: throw AnkiReadException("AnkiDroid didn't answer")
        cursor.use {
            while (it.moveToNext()) {
                val modelId = it.getLong(0)
                val names = fieldNamesByModel.getOrPut(modelId) { api.getFieldList(modelId)?.toList() ?: emptyList() }
                notes += AnkiNote(names, it.getString(1).orEmpty().split(FIELD_SEPARATOR))
            }
        }
        return notes
    }

    private fun <T> guarded(read: () -> T): T = try {
        read()
    } catch (e: SecurityException) {
        throw AnkiReadException("Allow AnkiDroid access", e)
    } catch (e: IllegalStateException) {
        throw AnkiReadException(ANKI_ERROR_LABEL, e)
    } catch (e: IllegalArgumentException) {
        throw AnkiReadException(ANKI_ERROR_LABEL, e)
    }

    /** Hands [file] to AnkiDroid's media folder and returns what it answered, or null. */
    private fun addMedia(api: AddContentApi, ankiPackage: String, file: File, type: String): String? {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        context.grantUriPermission(ankiPackage, uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        return try {
            api.addMediaFromUri(uri, "shiori_${System.currentTimeMillis()}", type)
        } finally {
            context.revokeUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    /** Runtime permission request (dangerous permission); pass the result to requestPermissions. */
    fun requestPermissionIntent(): Array<String> = arrayOf(PERMISSION)

    /** Opens the store listing for AnkiDroid. */
    fun installIntent(): Intent = Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=com.ichi2.anki"))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    companion object {
        const val PERMISSION = "com.ichi2.anki.permission.READ_WRITE_DATABASE"
        private const val FIELD_SEPARATOR = "\u001f"
    }
}

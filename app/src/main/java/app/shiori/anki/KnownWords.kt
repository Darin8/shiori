package app.shiori.anki

import android.content.SharedPreferences
import android.util.Log
import app.shiori.LOG_TAG
import app.shiori.dict.toHiragana
import app.shiori.layout.isKanaChar
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** One note read from AnkiDroid: its note type's field names and the note's values in the same order. */
class AnkiNote(val fieldNames: List<String>, val values: List<String>)

/** A read of AnkiDroid that failed in a way worth showing the user. */
class AnkiReadException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** What [KnownWords] needs from AnkiDroid. Every function blocks (ContentProvider), so call them off the main thread. */
interface KnownNoteSource {
    /** Why notes can't be read (AnkiDroid missing, permission missing), or null when they can. */
    fun accessProblem(): String?
    fun deckNames(): List<String>
    /** Distinct field names across all note types, in the order they first appear. */
    fun fieldNames(): List<String>
    /** The notes in [deck] and its subdecks. */
    fun notes(deck: String): List<AnkiNote>
}

/** Which decks count as known and which field holds the word; a blank [field] means the default rule. */
data class KnownWordsSettings(val decks: Set<String> = emptySet(), val field: String = "")

/** Where [KnownWordsSettings] are kept. */
interface KnownWordsSettingsStore {
    fun load(): KnownWordsSettings
    fun save(settings: KnownWordsSettings)
}

/** Keys are stored on users' devices: never change them without a migration. */
class PrefsKnownWordsSettings(private val prefs: SharedPreferences) : KnownWordsSettingsStore {
    override fun load() = KnownWordsSettings(
        decks = prefs.getString(DECKS_KEY, null)?.split('\n')?.filter { it.isNotEmpty() }?.toSet() ?: emptySet(),
        field = prefs.getString(FIELD_KEY, null) ?: "",
    )

    override fun save(settings: KnownWordsSettings) {
        prefs.edit()
            .putString(DECKS_KEY, settings.decks.joinToString("\n"))
            .putString(FIELD_KEY, settings.field)
            .apply()
    }

    private companion object {
        const val DECKS_KEY = "known.decks"
        const val FIELD_KEY = "known.field"
    }
}

/** The words read last time and when, as a text file: the read time on the first line, then one word per line. */
class KnownWordsFile(private val file: File) {
    class Snapshot(val words: Set<String>, val readAtMillis: Long)

    fun load(): Snapshot? {
        if (!file.isFile) return null
        val lines = file.readLines()
        val readAt = lines.firstOrNull()?.toLongOrNull() ?: return null
        return Snapshot(lines.drop(1).filter { it.isNotEmpty() }.toSet(), readAt)
    }

    fun save(snapshot: Snapshot) {
        val temp = File(file.path + ".tmp")
        temp.writeText(buildString {
            append(snapshot.readAtMillis).append('\n')
            snapshot.words.forEach { append(it).append('\n') }
        })
        Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
    }

    fun clear() {
        file.delete()
    }
}

/** What the Settings row shows: [count] known words read at [readAtMillis], and a [problem] from the last read, if any. */
data class KnownWordsStatus(
    val count: Int = 0,
    val readAtMillis: Long? = null,
    val refreshing: Boolean = false,
    val problem: String? = null,
)

/**
 * The words the user already knows, taken from the Anki decks they picked. [words] holds them folded for matching
 * (see [foldKana]); use [isKnown] or [isKnownWord] to ask about a dictionary entry. The set is read from [file] by
 * [start] and re-read from AnkiDroid when it is older than [STALE_AFTER_MILLIS] or when [refresh] is called.
 */
class KnownWords(
    private val file: KnownWordsFile,
    private val source: KnownNoteSource,
    private val settingsStore: KnownWordsSettingsStore,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val _words = MutableStateFlow<Set<String>>(emptySet())
    val words: StateFlow<Set<String>> = _words.asStateFlow()

    private val _settings = MutableStateFlow(settingsStore.load())
    val settings: StateFlow<KnownWordsSettings> = _settings.asStateFlow()

    private val _status = MutableStateFlow(KnownWordsStatus())
    val status: StateFlow<KnownWordsStatus> = _status.asStateFlow()

    private val refreshLock = Mutex()

    fun isKnown(expression: String, reading: String) = isKnownWord(_words.value, expression, reading)

    /** Loads the saved words, then re-reads AnkiDroid if they are stale. */
    suspend fun start() {
        withContext(io) {
            try {
                file.load()?.let { snapshot ->
                    _words.value = snapshot.words
                    _status.update { it.copy(count = snapshot.words.size, readAtMillis = snapshot.readAtMillis) }
                }
            } catch (e: IOException) {
                Log.e(LOG_TAG, "Known words file unreadable", e)
            }
        }
        refreshIfStale()
    }

    suspend fun refreshIfStale() {
        if (_settings.value.decks.isNotEmpty() && isStale(_status.value.readAtMillis, clock())) refresh()
    }

    fun setDecks(decks: Set<String>) = changeSettings(_settings.value.copy(decks = decks))

    fun setField(field: String) = changeSettings(_settings.value.copy(field = field))

    private fun changeSettings(next: KnownWordsSettings) {
        if (next == _settings.value) return
        _settings.value = next
        settingsStore.save(next)
        scope.launch { refresh() }
    }

    /** The deck names AnkiDroid offers; empty when it can't be read. */
    suspend fun availableDecks(): List<String> = readOrEmpty { source.deckNames().sorted() }

    /** The field names the user can choose from. */
    suspend fun availableFields(): List<String> = readOrEmpty { source.fieldNames() }

    private suspend fun readOrEmpty(read: () -> List<String>): List<String> = withContext(io) {
        if (source.accessProblem() != null) return@withContext emptyList()
        try {
            read()
        } catch (e: AnkiReadException) {
            Log.e(LOG_TAG, "AnkiDroid list failed", e)
            emptyList()
        }
    }

    /** Re-reads the picked decks from AnkiDroid. A failed read keeps the words already known and reports why in [status]. */
    suspend fun refresh() {
        refreshLock.withLock {
            _status.update { it.copy(refreshing = true) }
            try {
                withContext(io) { read(_settings.value) }
            } finally {
                _status.update { it.copy(refreshing = false) }
            }
        }
    }

    private fun read(settings: KnownWordsSettings) {
        if (settings.decks.isEmpty()) {
            file.clear()
            _words.value = emptySet()
            _status.update { it.copy(count = 0, readAtMillis = null, problem = null) }
            return
        }
        val problem = source.accessProblem()
        if (problem != null) {
            _status.update { it.copy(problem = problem) }
            return
        }
        try {
            val words = HashSet<String>()
            for (deck in settings.decks) {
                for (note in source.notes(deck)) {
                    val index = wordFieldIndex(note.fieldNames, settings.field) ?: continue
                    val word = cleanNoteWord(note.values.getOrNull(index).orEmpty())
                    if (word.isNotEmpty()) words += foldKana(word)
                }
            }
            val now = clock()
            file.save(KnownWordsFile.Snapshot(words, now))
            _words.value = words
            _status.update { it.copy(count = words.size, readAtMillis = now, problem = null) }
        } catch (e: AnkiReadException) {
            Log.e(LOG_TAG, "Known words read failed", e)
            _status.update { it.copy(problem = e.message ?: "Couldn't read AnkiDroid") }
        } catch (e: IOException) {
            Log.e(LOG_TAG, "Known words not saved", e)
            _status.update { it.copy(problem = "Couldn't save the known words") }
        }
    }

    companion object {
        const val STALE_AFTER_MILLIS = 6 * 60 * 60 * 1000L
    }
}

/** True when there is no read yet or it is older than [KnownWords.STALE_AFTER_MILLIS]. */
fun isStale(readAtMillis: Long?, nowMillis: Long): Boolean =
    readAtMillis == null || nowMillis - readAtMillis >= KnownWords.STALE_AFTER_MILLIS

private val DEFAULT_WORD_FIELDS = listOf("word", "expression", "key", "vocab", "front")

/** Index of the field holding the word: the one named [chosen], else the first of the usual names, else the first field. */
fun wordFieldIndex(fieldNames: List<String>, chosen: String): Int? {
    if (fieldNames.isEmpty()) return null
    if (chosen.isNotBlank()) fieldNames.indexOf(chosen).takeIf { it >= 0 }?.let { return it }
    val usual = fieldNames.indexOfFirst { it.trim().lowercase() in DEFAULT_WORD_FIELDS }
    return if (usual >= 0) usual else 0
}

private val HTML_TAG = Regex("<[^>]*>")
private val FURIGANA = Regex("\\[[^\\]]*]")

/** A note's word field as plain text: no HTML, no `漢字[かんじ]` readings, no whitespace. */
fun cleanNoteWord(raw: String): String {
    val text = raw.replace(HTML_TAG, "")
        .replace("&nbsp;", " ").replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&")
        .replace(FURIGANA, "")
    return text.filterNot { it.isWhitespace() }
}

/** The Anki search that matches the notes of [deck] and its subdecks. */
fun deckSearch(deck: String): String = "deck:\"" + deck.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

/** Katakana to hiragana, so ネコ and ねこ match. */
fun foldKana(word: String): String = toHiragana(word)

/** Whether [expression] is in [known], or, for a kana-only entry, its [reading]. [known] holds words folded by [foldKana]. */
fun isKnownWord(known: Set<String>, expression: String, reading: String): Boolean {
    if (known.isEmpty()) return false
    if (foldKana(expression) in known) return true
    return expression.isNotEmpty() && expression.all(::isKanaChar) && foldKana(reading) in known
}

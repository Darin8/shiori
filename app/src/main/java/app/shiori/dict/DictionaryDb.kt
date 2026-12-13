package app.shiori.dict

import app.shiori.LOG_TAG
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.io.Closeable
import java.io.InputStream

data class TermEntry(
    val expression: String,
    val reading: String,
    val rules: Set<String>,
    val score: Int,
    val glossaryJson: String,
    val sequence: Int,
    val dictionary: String,
    /** Term-row definition tags (e.g. "priority form", "★"), ordered like Yomitan's tag grouping (tag order, then name). */
    val definitionTags: List<String> = emptyList(),
    /** Position of the entry's dictionary in the user's dictionary order (Yomitan's dictionaryIndex). */
    val dictionaryIndex: Int = 0,
)

data class Frequency(val dictionary: String, val value: Int, val display: String)

data class DictInfo(val title: String, val revision: String?, val enabled: Boolean, val position: Int)

/** Yomitan dictionaries in SQLite. name = null gives an in-memory database. */
class DictionaryDb(context: Context, name: String? = "dict.db") : Closeable, DictionaryStore, KanjiStore {
    /** Held for the length of a dictionary import, so a manual and a downloaded import never overlap. */
    val importLock = java.util.concurrent.locks.ReentrantLock()

    private val helper = object : SQLiteOpenHelper(context, name, null, 6) {
        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE terms(expression TEXT NOT NULL, reading TEXT NOT NULL, rules TEXT NOT NULL, " +
                    "score INTEGER NOT NULL, glossary TEXT NOT NULL, sequence INTEGER NOT NULL, dictionary TEXT NOT NULL, " +
                    "def_tags TEXT NOT NULL DEFAULT '')"
            )
            db.execSQL("CREATE INDEX terms_expression ON terms(expression)")
            db.execSQL("CREATE INDEX terms_reading ON terms(reading)")
            db.execSQL(
                "CREATE TABLE meta(expression TEXT NOT NULL, reading TEXT, mode TEXT NOT NULL, " +
                    "value INTEGER NOT NULL, display TEXT NOT NULL, dictionary TEXT NOT NULL)"
            )
            db.execSQL("CREATE INDEX meta_expression ON meta(expression)")
            db.execSQL(
                "CREATE TABLE dicts(title TEXT NOT NULL UNIQUE, revision TEXT, kind TEXT NOT NULL, " +
                    "enabled INTEGER NOT NULL DEFAULT 1, position INTEGER)"
            )
            db.execSQL("CREATE TABLE tags(dictionary TEXT NOT NULL, name TEXT NOT NULL, ord INTEGER NOT NULL)")
            createGlossIndex(db)
            createPitchTable(db)
            createKanjiTables(db)
        }

        // Databases before version 2 lack definition tags and are rebuilt. Versions 3 to 6 add columns and tables in place: never drop tables, imported rows are expensive to rebuild.
        // [GlossIndexer] fills the version 4 English full-text table in the background.
        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
            if (oldVersion < 2) {
                for (table in listOf("terms", "meta", "dicts", "tags")) db.execSQL("DROP TABLE IF EXISTS $table")
                onCreate(db)
                return
            }
            if (oldVersion < 3) {
                db.execSQL("ALTER TABLE dicts ADD COLUMN enabled INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE dicts ADD COLUMN position INTEGER")
                db.execSQL("UPDATE dicts SET position = rowid")
                val n = db.rawQuery("SELECT COUNT(*) FROM dicts", null).use { c -> c.moveToFirst(); c.getLong(0) }
                android.util.Log.i(LOG_TAG, "dict db migrated v$oldVersion to v$newVersion, kept $n dictionaries")
            }
            if (oldVersion < 4) {
                createGlossIndex(db)
                // Everything imported so far still has to be indexed; later imports index themselves.
                val last = db.rawQuery("SELECT COALESCE(MAX(rowid), 0) FROM terms", null).use { c -> c.moveToFirst(); c.getLong(0) }
                if (last > 0) db.execSQL("INSERT INTO gloss_backfill(id, next_rowid, last_rowid) VALUES(1, 0, ?)", arrayOf<Any>(last))
            }
            // Dictionaries imported before version 5 have no pitch rows until they are imported again.
            if (oldVersion < 5) createPitchTable(db)
            // Kanji and stroke rows appear when a KANJIDIC or KanjiVG dictionary is imported.
            if (oldVersion < 6) createKanjiTables(db)
        }
    }

    internal val db: SQLiteDatabase get() = helper.writableDatabase

    private fun createGlossIndex(db: SQLiteDatabase) {
        db.execSQL("CREATE VIRTUAL TABLE gloss_fts USING fts4(gloss, tokenize=porter)")
        db.execSQL("CREATE TABLE gloss_backfill(id INTEGER PRIMARY KEY CHECK(id = 1), next_rowid INTEGER NOT NULL, last_rowid INTEGER NOT NULL)")
    }

    /** Readings are stored in hiragana so a katakana reading in the term dictionary still finds its pitch. */
    private fun createPitchTable(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE pitch(expression TEXT NOT NULL, reading TEXT NOT NULL, position INTEGER NOT NULL, dictionary TEXT NOT NULL)")
        db.execSQL("CREATE INDEX pitch_expression ON pitch(expression)")
    }

    private fun createKanjiTables(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE kanji(character TEXT NOT NULL, onyomi TEXT NOT NULL, kunyomi TEXT NOT NULL, tags TEXT NOT NULL, " +
                "meanings TEXT NOT NULL, stats TEXT NOT NULL, dictionary TEXT NOT NULL)"
        )
        db.execSQL("CREATE INDEX kanji_character ON kanji(character)")
        db.execSQL("CREATE TABLE strokes(character TEXT NOT NULL, paths TEXT NOT NULL, numbers TEXT NOT NULL, dictionary TEXT NOT NULL)")
        db.execSQL("CREATE INDEX strokes_character ON strokes(character)")
    }

    private fun tagOrders(): Map<Pair<String, String>, Int> {
        val out = HashMap<Pair<String, String>, Int>()
        db.rawQuery("SELECT dictionary, name, ord FROM tags", null).use { c ->
            while (c.moveToNext()) out[c.getString(0) to c.getString(1)] = c.getInt(2)
        }
        return out
    }

    fun findTerms(texts: Collection<String>): List<TermEntry> {
        val out = ArrayList<TermEntry>()
        val orders by lazy { tagOrders() }
        for (chunk in texts.distinct().chunked(MAX_PARAMS / 2)) {
            val marks = chunk.joinToString(",") { "?" }
            out += queryTerms("(t.expression IN ($marks) OR t.reading IN ($marks))", (chunk + chunk).toTypedArray()) { orders }
        }
        return out
    }

    /** Every row (all senses and the `forms` row of a per-sense dictionary) for exactly this headword and reading. */
    fun termsOf(expression: String, reading: String): List<TermEntry> =
        queryTerms("t.expression = ? AND t.reading = ?", arrayOf(expression, reading)) { tagOrders() }

    private fun queryTerms(where: String, args: Array<String>, orders: () -> Map<Pair<String, String>, Int>): List<TermEntry> {
        val out = ArrayList<TermEntry>()
        val tagOrder by lazy(orders)
        db.rawQuery(
            "SELECT t.expression, t.reading, t.rules, t.score, t.glossary, t.sequence, t.dictionary, t.def_tags, " +
                "d.position FROM terms t JOIN dicts d ON d.title = t.dictionary " +
                "WHERE d.enabled = 1 AND $where ORDER BY d.position, t.score DESC, t.rowid",
            args,
        ).use { c ->
            while (c.moveToNext()) {
                out += TermEntry(
                    expression = c.getString(0),
                    reading = c.getString(1),
                    rules = c.getString(2).split(' ').filter { it.isNotEmpty() }.toSet(),
                    score = c.getInt(3),
                    glossaryJson = c.getString(4),
                    sequence = c.getInt(5),
                    dictionary = c.getString(6),
                    definitionTags = c.getString(7).split(' ').filter { it.isNotEmpty() }.let { names ->
                        val dict = c.getString(6)
                        names.distinct().sortedWith(compareBy({ tagOrder[dict to it] ?: 0 }, { it }))
                    },
                    dictionaryIndex = c.getInt(8),
                )
            }
        }
        return out
    }

    fun frequencies(expression: String, reading: String): List<Frequency> {
        val out = ArrayList<Frequency>()
        db.rawQuery(
            "SELECT m.dictionary, m.value, m.display FROM meta m JOIN dicts d ON d.title = m.dictionary " +
                "WHERE d.enabled = 1 AND m.expression = ? AND m.mode = 'freq' AND (m.reading IS NULL OR m.reading = ?) " +
                "ORDER BY d.position, m.rowid",
            arrayOf(expression, reading),
        ).use { c ->
            while (c.moveToNext()) out += Frequency(c.getString(0), c.getInt(1), c.getString(2))
        }
        return out
    }

    fun pitches(expression: String, reading: String): List<PitchAccent> {
        val out = ArrayList<PitchAccent>()
        db.rawQuery(
            "SELECT p.dictionary, p.position FROM pitch p JOIN dicts d ON d.title = p.dictionary " +
                "WHERE d.enabled = 1 AND p.expression = ? AND p.reading = ? ORDER BY d.position, p.rowid",
            arrayOf(expression, toHiragana(reading)),
        ).use { c ->
            while (c.moveToNext()) out += PitchAccent(c.getString(0), c.getInt(1))
        }
        return out
    }

    /** All imported dictionaries in the user's order. */
    override fun dictionaryInfos(): List<DictInfo> {
        val out = ArrayList<DictInfo>()
        db.rawQuery("SELECT title, revision, enabled FROM dicts ORDER BY position, rowid", null).use { c ->
            while (c.moveToNext()) out += DictInfo(c.getString(0), c.getString(1), c.getInt(2) != 0, out.size + 1)
        }
        return out
    }

    /** Titles of all imported dictionaries in order. */
    fun dictionaries(): List<String> = dictionaryInfos().map { it.title }

    fun enabledDictionaries(): List<String> = dictionaryInfos().filter { it.enabled }.map { it.title }

    override fun setEnabled(title: String, enabled: Boolean) {
        db.execSQL("UPDATE dicts SET enabled = ? WHERE title = ?", arrayOf<Any>(if (enabled) 1 else 0, title))
    }

    /** Moves [title] one place up (delta -1) or down (+1) and renumbers positions 1..n. */
    override fun move(title: String, delta: Int) {
        val titles = dictionaries().toMutableList()
        val i = titles.indexOf(title)
        val j = i + delta
        if (i < 0 || j !in titles.indices) return
        titles[i] = titles[j].also { titles[j] = titles[i] }
        db.beginTransaction()
        try {
            titles.forEachIndexed { k, t -> db.execSQL("UPDATE dicts SET position = ? WHERE title = ?", arrayOf<Any>(k + 1, t)) }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    /** Removes the dictionary's rows from every table in one transaction. */
    override fun delete(title: String) {
        db.beginTransaction()
        try {
            deleteDictionaryRows(db, title)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    override fun kanji(characters: List<String>): Map<String, KanjiInfo> {
        val out = LinkedHashMap<String, KanjiInfo>()
        for (chunk in characters.distinct().chunked(MAX_PARAMS)) {
            val marks = chunk.joinToString(",") { "?" }
            db.rawQuery(
                "SELECT k.character, k.onyomi, k.kunyomi, k.tags, k.meanings, k.stats FROM kanji k " +
                    "JOIN dicts d ON d.title = k.dictionary WHERE d.enabled = 1 AND k.character IN ($marks) ORDER BY d.position, k.rowid",
                chunk.toTypedArray(),
            ).use { c ->
                while (c.moveToNext()) {
                    val character = c.getString(0)
                    if (character !in out) out[character] = parseKanjiInfo(character, c.getString(1), c.getString(2), c.getString(3), c.getString(4), c.getString(5))
                }
            }
        }
        return out
    }

    override fun strokes(characters: List<String>): Map<String, KanjiStrokes> {
        val out = LinkedHashMap<String, KanjiStrokes>()
        for (chunk in characters.distinct().chunked(MAX_PARAMS)) {
            val marks = chunk.joinToString(",") { "?" }
            db.rawQuery(
                "SELECT s.character, s.paths, s.numbers FROM strokes s JOIN dicts d ON d.title = s.dictionary " +
                    "WHERE d.enabled = 1 AND s.character IN ($marks) ORDER BY d.position, s.rowid",
                chunk.toTypedArray(),
            ).use { c ->
                while (c.moveToNext()) {
                    val character = c.getString(0)
                    if (character !in out) out[character] = decodeStrokes(c.getString(1), c.getString(2))
                }
            }
        }
        return out
    }

    override fun hasDictionaryOfKind(kind: String): Boolean =
        db.rawQuery("SELECT 1 FROM dicts WHERE kind = ? AND enabled = 1 LIMIT 1", arrayOf(kind)).use { it.moveToFirst() }

    override fun import(zip: InputStream): String = importYomitanZip(zip, this)

    /** Row counts per table, for logging. */
    internal fun counts(): Map<String, Long> = listOf("terms", "meta", "dicts", "tags").associateWith { table ->
        db.rawQuery("SELECT COUNT(*) FROM $table", null).use { c -> c.moveToFirst(); c.getLong(0) }
    }

    override fun close() = helper.close()

    private companion object {
        const val MAX_PARAMS = 500
    }
}

/** Every table that keeps rows per dictionary; the full-text index is cleared first by [deleteGlossIndexRows]. */
private val DICTIONARY_TABLES = listOf("terms", "meta", "pitch", "tags", "kanji", "strokes")

/** Removes a dictionary's rows from every table, its `dicts` row included. */
internal fun deleteDictionaryRows(db: SQLiteDatabase, title: String) {
    deleteGlossIndexRows(db, title)
    for (table in DICTIONARY_TABLES) db.execSQL("DELETE FROM $table WHERE dictionary = ?", arrayOf(title))
    db.execSQL("DELETE FROM dicts WHERE title = ?", arrayOf(title))
}

/** Removes the full-text rows of a dictionary's terms (call before deleting the terms). */
internal fun deleteGlossIndexRows(db: SQLiteDatabase, dictionary: String) {
    db.execSQL("DELETE FROM gloss_fts WHERE docid IN (SELECT rowid FROM terms WHERE dictionary = ?)", arrayOf(dictionary))
}


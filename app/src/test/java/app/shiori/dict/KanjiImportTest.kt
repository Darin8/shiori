package app.shiori.dict

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class KanjiImportTest {
    private lateinit var db: DictionaryDb

    @Before fun setUp() {
        db = DictionaryDb(ApplicationProvider.getApplicationContext(), null)
    }

    @After fun tearDown() = db.close()

    private fun zip(files: Map<String, String>): ByteArrayInputStream {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            for ((name, text) in files) {
                z.putNextEntry(ZipEntry(name))
                z.write(text.toByteArray())
                z.closeEntry()
            }
        }
        return ByteArrayInputStream(out.toByteArray())
    }

    private fun kanjidic() = zip(
        mapOf(
            "index.json" to """{"title":"KANJIDIC [2026-343]","format":3,"revision":"r1"}""",
            "kanji_bank_1.json" to """[["亜","ア","つ.ぐ","jouyou",["Asia","rank next"],{"grade":"8","jlpt":"1","strokes":"7"}],
                ["橋","キョウ","はし","jouyou",["bridge"],{"grade":"3","strokes":"16"}]]""",
            "tag_bank_1.json" to """[["jouyou","frequent",-5,"regular-use",0]]""",
        ),
    )

    private fun kanjivg() = zip(
        mapOf(
            "kanji/06a4b.svg" to """<svg><path id="kvg:06a4b-s1" kvg:type="㇐" d="M1,2c3,4,5,6,7,8"/>
                <path id="kvg:06a4b-s2" d="M9,9h5"/><text transform="matrix(1 0 0 1 5.25 39.13)">1</text></svg>""",
            "kanji/06a4b-Kaisho.svg" to """<svg><path d="M0,0"/></svg>""",
            "kanji/04e9c.svg" to """<svg><path d="M3,3h9"/></svg>""",
        ),
    )

    @Test fun `kanji bank rows import with their stats and meanings`() {
        assertEquals("KANJIDIC [2026-343]", importYomitanZip(kanjidic(), db))
        val k = db.kanji(listOf("亜", "橋", "無"))
        assertEquals(setOf("亜", "橋"), k.keys)
        assertEquals(listOf("ア"), k.getValue("亜").onyomi)
        assertEquals(listOf("つ.ぐ"), k.getValue("亜").kunyomi)
        assertEquals(listOf("Asia", "rank next"), k.getValue("亜").meanings)
        assertEquals(7, k.getValue("亜").strokeCount)
        assertEquals("Grade 3", k.getValue("橋").gradeLabel)
        assertTrue(db.hasDictionaryOfKind(KIND_KANJI))
        assertFalse(db.hasDictionaryOfKind(KIND_STROKES))
    }

    @Test fun `kanji of a disabled dictionary are not offered`() {
        importYomitanZip(kanjidic(), db)
        db.setEnabled("KANJIDIC [2026-343]", false)
        assertTrue(db.kanji(listOf("亜")).isEmpty())
        assertFalse(db.hasDictionaryOfKind(KIND_KANJI))
    }

    @Test fun `KanjiVG zip stores strokes per character and skips variants`() {
        assertEquals(KANJIVG_TITLE, importYomitanZip(kanjivg(), db))
        val s = db.strokes(listOf("橋", "亜", "無"))
        assertEquals(setOf("橋", "亜"), s.keys)
        assertEquals(listOf("M1,2c3,4,5,6,7,8", "M9,9h5"), s.getValue("橋").paths)
        assertEquals(listOf(StrokeNumber(5.25f, 39.13f)), s.getValue("橋").numbers)
        assertTrue(db.hasDictionaryOfKind(KIND_STROKES))
        assertEquals(listOf(KANJIVG_TITLE), db.dictionaries())
    }

    @Test fun `re-import replaces rows and keeps the dictionary's place`() {
        importYomitanZip(kanjivg(), db)
        importYomitanZip(kanjidic(), db)
        db.setEnabled(KANJIVG_TITLE, false)
        importYomitanZip(kanjivg(), db)
        assertEquals(listOf(KANJIVG_TITLE, "KANJIDIC [2026-343]"), db.dictionaries())
        assertFalse(db.dictionaryInfos().first().enabled)
        db.setEnabled(KANJIVG_TITLE, true)
        assertEquals(2, db.strokes(listOf("橋", "亜")).size)
        assertEquals(2, db.counts().getValue("dicts"))
    }

    @Test fun `delete removes kanji and stroke rows`() {
        importYomitanZip(kanjidic(), db)
        importYomitanZip(kanjivg(), db)
        db.delete("KANJIDIC [2026-343]")
        db.delete(KANJIVG_TITLE)
        assertTrue(db.kanji(listOf("亜")).isEmpty())
        assertTrue(db.strokes(listOf("橋")).isEmpty())
        for (table in listOf("kanji", "strokes")) {
            val n = db.db.rawQuery("SELECT COUNT(*) FROM $table", null).use { c -> c.moveToFirst(); c.getLong(0) }
            assertEquals(table, 0L, n)
        }
        assertTrue(db.dictionaries().isEmpty())
    }

    @Test fun `a zip with neither index nor strokes is rejected`() {
        val failure = runCatching { importYomitanZip(zip(mapOf("readme.txt" to "x")), db) }.exceptionOrNull()
        assertNotNull(failure)
        assertNull(db.dictionaries().firstOrNull())
    }

    @Test fun `version 5 database gains the kanji tables and keeps its dictionaries`() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        ctx.deleteDatabase("v5.db")
        val old = ctx.openOrCreateDatabase("v5.db", Context.MODE_PRIVATE, null)
        old.execSQL(
            "CREATE TABLE terms(expression TEXT NOT NULL, reading TEXT NOT NULL, rules TEXT NOT NULL, score INTEGER NOT NULL, " +
                "glossary TEXT NOT NULL, sequence INTEGER NOT NULL, dictionary TEXT NOT NULL, def_tags TEXT NOT NULL DEFAULT '')"
        )
        old.execSQL("CREATE TABLE meta(expression TEXT NOT NULL, reading TEXT, mode TEXT NOT NULL, value INTEGER NOT NULL, display TEXT NOT NULL, dictionary TEXT NOT NULL)")
        old.execSQL("CREATE TABLE dicts(title TEXT NOT NULL UNIQUE, revision TEXT, kind TEXT NOT NULL, enabled INTEGER NOT NULL DEFAULT 1, position INTEGER)")
        old.execSQL("CREATE TABLE tags(dictionary TEXT NOT NULL, name TEXT NOT NULL, ord INTEGER NOT NULL)")
        old.execSQL("CREATE VIRTUAL TABLE gloss_fts USING fts4(gloss, tokenize=porter)")
        old.execSQL("CREATE TABLE gloss_backfill(id INTEGER PRIMARY KEY CHECK(id = 1), next_rowid INTEGER NOT NULL, last_rowid INTEGER NOT NULL)")
        old.execSQL("CREATE TABLE pitch(expression TEXT NOT NULL, reading TEXT NOT NULL, position INTEGER NOT NULL, dictionary TEXT NOT NULL)")
        old.execSQL("INSERT INTO dicts(title, revision, kind, enabled, position) VALUES('Old', 'r', 'terms', 1, 1)")
        old.execSQL("INSERT INTO terms VALUES('橋', 'はし', '', 1, '[]', 1, 'Old', '')")
        old.version = 5
        old.close()

        val migrated = DictionaryDb(ctx, "v5.db")
        try {
            assertEquals(listOf("Old"), migrated.dictionaries())
            assertEquals(1, migrated.findTerms(listOf("橋")).size)
            assertTrue(migrated.kanji(listOf("橋")).isEmpty())
            assertEquals(KANJIVG_TITLE, importYomitanZip(kanjivg(), migrated))
            assertEquals(2, migrated.strokes(listOf("橋", "亜")).size)
            migrated.delete(KANJIVG_TITLE)
            assertEquals(listOf("Old"), migrated.dictionaries())
        } finally {
            migrated.close()
            ctx.deleteDatabase("v5.db")
        }
    }
}

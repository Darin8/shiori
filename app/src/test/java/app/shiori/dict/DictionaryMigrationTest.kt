package app.shiori.dict

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DictionaryMigrationTest {
    @Test fun `version 4 database gains the pitch table and keeps its dictionaries`() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        ctx.deleteDatabase("v4.db")
        val old = ctx.openOrCreateDatabase("v4.db", Context.MODE_PRIVATE, null)
        old.execSQL(
            "CREATE TABLE terms(expression TEXT NOT NULL, reading TEXT NOT NULL, rules TEXT NOT NULL, score INTEGER NOT NULL, " +
                "glossary TEXT NOT NULL, sequence INTEGER NOT NULL, dictionary TEXT NOT NULL, def_tags TEXT NOT NULL DEFAULT '')"
        )
        old.execSQL("CREATE TABLE meta(expression TEXT NOT NULL, reading TEXT, mode TEXT NOT NULL, value INTEGER NOT NULL, display TEXT NOT NULL, dictionary TEXT NOT NULL)")
        old.execSQL("CREATE TABLE dicts(title TEXT NOT NULL UNIQUE, revision TEXT, kind TEXT NOT NULL, enabled INTEGER NOT NULL DEFAULT 1, position INTEGER)")
        old.execSQL("CREATE TABLE tags(dictionary TEXT NOT NULL, name TEXT NOT NULL, ord INTEGER NOT NULL)")
        old.execSQL("CREATE VIRTUAL TABLE gloss_fts USING fts4(gloss, tokenize=porter)")
        old.execSQL("CREATE TABLE gloss_backfill(id INTEGER PRIMARY KEY CHECK(id = 1), next_rowid INTEGER NOT NULL, last_rowid INTEGER NOT NULL)")
        old.execSQL("INSERT INTO dicts(title, revision, kind, enabled, position) VALUES('Old', 'r', 'terms', 1, 1)")
        old.execSQL("INSERT INTO terms VALUES('橋', 'はし', '', 1, '[]', 1, 'Old', '')")
        old.version = 4
        old.close()

        val db = DictionaryDb(ctx, "v4.db")
        try {
            assertEquals(listOf("Old"), db.dictionaries())
            assertEquals(1, db.findTerms(listOf("橋")).size)
            assertTrue(db.pitches("橋", "はし").isEmpty())
            db.db.execSQL("INSERT INTO pitch VALUES('橋', 'はし', 2, 'Old')")
            assertEquals(listOf(PitchAccent("Old", 2)), db.pitches("橋", "はし"))
        } finally {
            db.close()
            ctx.deleteDatabase("v4.db")
        }
    }
}

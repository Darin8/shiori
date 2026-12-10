package app.shiori.dict

import java.util.zip.ZipFile

/** Title the KanjiVG import is listed under; it is also the identity of its recommended download. */
const val KANJIVG_TITLE = "KanjiVG"

// KanjiVG names a file after the character's code point in hex; variants carry a suffix ("06f22-Kaisho.svg") and are skipped.
private val SVG_NAME = Regex("""(?:.*/)?([0-9a-f]{4,5})\.svg""")
private val STROKE_PATH = Regex("""<path\b[^>]*?\sd="([^"]+)"""")
private val STROKE_NUMBER = Regex("""<text transform="matrix\(1 0 0 1 (-?[\d.]+) (-?[\d.]+)\)">""")

internal fun isKanjiVgZip(zf: ZipFile): Boolean = zf.entries().asSequence().any { SVG_NAME.matches(it.name) }

/**
 * Imports KanjiVG's "main" release zip. Only the stroke paths and number positions of each character are kept, not
 * the SVGs. Re-importing replaces the previous rows.
 */
internal fun importKanjiVg(zf: ZipFile, db: DictionaryDb): String {
    val sqlite = db.db
    sqlite.beginTransaction()
    try {
        val previous = removeDictionary(sqlite, KANJIVG_TITLE)
        val st = sqlite.compileStatement("INSERT INTO strokes(character, paths, numbers, dictionary) VALUES(?,?,?,?)")
        try {
            for (entry in zf.entries()) {
                val hex = SVG_NAME.matchEntire(entry.name)?.groupValues?.get(1) ?: continue
                val character = String(Character.toChars(hex.toInt(16)))
                val svg = zf.getInputStream(entry).use { it.readBytes().decodeToString() }
                val strokes = parseKanjiVgSvg(svg) ?: continue
                val (paths, numbers) = encodeStrokes(strokes)
                st.clearBindings()
                st.bindString(1, character)
                st.bindString(2, paths)
                st.bindString(3, numbers)
                st.bindString(4, KANJIVG_TITLE)
                st.executeInsert()
            }
        } finally {
            st.close()
        }
        registerDictionary(sqlite, KANJIVG_TITLE, null, KIND_STROKES, previous)
        sqlite.setTransactionSuccessful()
    } finally {
        sqlite.endTransaction()
    }
    return KANJIVG_TITLE
}

/** The stroke paths in drawing order and the stroke number positions; null for a file with no strokes. */
internal fun parseKanjiVgSvg(svg: String): KanjiStrokes? {
    val paths = STROKE_PATH.findAll(svg).map { it.groupValues[1] }.toList()
    if (paths.isEmpty()) return null
    val numbers = STROKE_NUMBER.findAll(svg).mapNotNull { m ->
        val x = m.groupValues[1].toFloatOrNull() ?: return@mapNotNull null
        val y = m.groupValues[2].toFloatOrNull() ?: return@mapNotNull null
        StrokeNumber(x, y)
    }.toList()
    return KanjiStrokes(paths, numbers)
}

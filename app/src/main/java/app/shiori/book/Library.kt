package app.shiori.book

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.io.File
import java.io.InputStream
import java.util.UUID
import java.util.zip.ZipFile

/** Where the reader is in a book: spine index, character offset into that chapter's text, and overall fraction. */
data class ReadingPosition(val chapter: Int = 0, val offset: Int = 0, val fraction: Double = 0.0)

data class BookRecord(
    val id: String,
    val title: String,
    val author: String?,
    val chapters: Int,
    val hasCover: Boolean,
    val position: ReadingPosition = ReadingPosition(),
    val addedAt: Long,
    val openedAt: Long = 0,
)

/**
 * The book shelf on disk: `root/<id>/book.epub`, `root/<id>/cover` (when the book has one) and one `root/library.json`
 * index. Imports validate the EPUB before anything is kept. Thread-safe; callers stay off the main thread.
 */
class Library(private val root: File, private val clock: () -> Long = System::currentTimeMillis) {
    private val index = File(root, "library.json")
    private val lock = Any()

    fun epub(id: String) = File(File(root, id), "book.epub")
    fun cover(id: String) = File(File(root, id), "cover")

    fun books(): List<BookRecord> = synchronized(lock) { load() }.sortedByDescending { maxOf(it.openedAt, it.addedAt) }

    fun book(id: String): BookRecord? = synchronized(lock) { load().firstOrNull { it.id == id } }

    /** Copies [input] in, parses it, extracts the cover. Throws [EpubException] (and keeps nothing) when it isn't a readable EPUB. */
    fun import(input: InputStream): BookRecord {
        root.mkdirs()
        val id = UUID.randomUUID().toString()
        val dir = File(root, id).apply { mkdirs() }
        try {
            val file = epub(id)
            input.use { i -> file.outputStream().use { i.copyTo(it) } }
            val book = try { Epub.read(file) } catch (e: EpubException) { throw e } catch (e: Exception) {
                throw EpubException("Not a readable EPUB: ${e.message}", e)
            }
            val hasCover = book.coverHref?.let { href ->
                ZipFile(file).use { z -> z.getEntry(href)?.let { e -> z.getInputStream(e).use { s -> cover(id).outputStream().use { s.copyTo(it) } }; true } }
            } ?: false
            val record = BookRecord(id, book.title, book.author, book.spine.size, hasCover, addedAt = clock())
            synchronized(lock) { save(load() + record) }
            return record
        } catch (e: Exception) {
            dir.deleteRecursively()
            throw e
        }
    }

    fun delete(id: String) = synchronized(lock) {
        save(load().filterNot { it.id == id })
        File(root, id).deleteRecursively()
    }

    fun savePosition(id: String, position: ReadingPosition) = update(id) { it.copy(position = position) }

    fun markOpened(id: String) = update(id) { it.copy(openedAt = clock()) }

    private fun update(id: String, f: (BookRecord) -> BookRecord) = synchronized(lock) {
        save(load().map { if (it.id == id) f(it) else it })
    }

    private fun load(): List<BookRecord> {
        if (!index.exists()) return emptyList()
        return try {
            Json.parseToJsonElement(index.readText()).jsonArray.mapNotNull { el ->
                val o = el.jsonObject
                val id = o.str("id") ?: return@mapNotNull null
                val pos = o["position"] as? JsonObject
                BookRecord(
                    id = id,
                    title = o.str("title") ?: "",
                    author = o.str("author"),
                    chapters = o.num("chapters")?.intOrNull ?: 0,
                    hasCover = (o["hasCover"] as? JsonPrimitive)?.contentOrNull == "true",
                    position = ReadingPosition(
                        pos?.num("chapter")?.intOrNull ?: 0,
                        pos?.num("offset")?.intOrNull ?: 0,
                        pos?.num("fraction")?.doubleOrNull ?: 0.0,
                    ),
                    addedAt = o.num("addedAt")?.longOrNull ?: 0,
                    openedAt = o.num("openedAt")?.longOrNull ?: 0,
                )
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    private fun save(books: List<BookRecord>) {
        root.mkdirs()
        val json = JsonArray(books.map { b ->
            buildJsonObject {
                put("id", b.id)
                put("title", b.title)
                b.author?.let { put("author", it) }
                put("chapters", b.chapters)
                put("hasCover", b.hasCover)
                put("position", buildJsonObject {
                    put("chapter", b.position.chapter)
                    put("offset", b.position.offset)
                    put("fraction", b.position.fraction)
                })
                put("addedAt", b.addedAt)
                put("openedAt", b.openedAt)
            }
        })
        // Write-then-rename so a crash mid-write never loses the shelf.
        val tmp = File(root, "library.json.tmp")
        tmp.writeText(json.toString())
        if (!tmp.renameTo(index)) { index.delete(); tmp.renameTo(index) }
    }

    private fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull
    private fun JsonObject.num(k: String) = this[k] as? JsonPrimitive
}

package app.shiori.book

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Builds small EPUBs on the fly. */
object TestEpubs {
    fun zip(file: File, entries: Map<String, String>, binary: Map<String, ByteArray> = emptyMap()): File {
        ZipOutputStream(file.outputStream()).use { z ->
            entries.forEach { (p, s) -> z.putNextEntry(ZipEntry(p)); z.write(s.toByteArray()); z.closeEntry() }
            binary.forEach { (p, b) -> z.putNextEntry(ZipEntry(p)); z.write(b); z.closeEntry() }
        }
        return file
    }

    private const val CONTAINER = """<?xml version="1.0"?>
<container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
  <rootfiles><rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/></rootfiles>
</container>"""

    fun chapter(title: String, body: String) = """<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE html>
<html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops" lang="ja">
<head><title>$title</title><link rel="stylesheet" href="../style/book.css"/></head>
<body>$body</body></html>"""

    fun epub3(file: File) = zip(
        file,
        mapOf(
            "mimetype" to "application/epub+zip",
            "META-INF/container.xml" to CONTAINER,
            "OEBPS/content.opf" to """<?xml version="1.0" encoding="UTF-8"?>
<package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="id">
  <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
    <dc:identifier id="id">test-1</dc:identifier>
    <dc:title>吾輩は猫である</dc:title>
    <dc:creator>夏目 漱石</dc:creator>
    <dc:language>ja</dc:language>
  </metadata>
  <manifest>
    <item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/>
    <item id="cover" href="images/cover%20art.jpg" media-type="image/jpeg" properties="cover-image"/>
    <item id="c1" href="text/ch1.xhtml" media-type="application/xhtml+xml"/>
    <item id="c2" href="text/ch2.xhtml" media-type="application/xhtml+xml"/>
    <item id="css" href="style/book.css" media-type="text/css"/>
  </manifest>
  <spine page-progression-direction="rtl">
    <itemref idref="c1"/>
    <itemref idref="c2" linear="no"/>
  </spine>
</package>""",
            "OEBPS/nav.xhtml" to """<?xml version="1.0" encoding="UTF-8"?>
<html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops">
<body><nav epub:type="toc"><ol>
  <li><a href="text/ch1.xhtml">一</a></li>
  <li><a href="text/ch2.xhtml#s2">二</a><ol><li><a href="text/ch2.xhtml#s3">二の三</a></li></ol></li>
</ol></nav></body></html>""",
            "OEBPS/text/ch1.xhtml" to chapter("一", "<p>吾輩は<ruby>猫<rt>ねこ</rt></ruby>である。名前はまだ無い。</p><p>どこで生れたかとんと見当がつかぬ。</p>"),
            "OEBPS/text/ch2.xhtml" to chapter("二", "<h2 id=\"s2\">二</h2><p>吾輩はここで始めて人間というものを見た。</p>"),
            "OEBPS/style/book.css" to "p { text-indent: 1em; }",
        ),
        binary = mapOf("OEBPS/images/cover art.jpg" to byteArrayOf(1, 2, 3)),
    )

    fun epub2(file: File) = zip(
        file,
        mapOf(
            "mimetype" to "application/epub+zip",
            "META-INF/container.xml" to CONTAINER,
            "OEBPS/content.opf" to """<?xml version="1.0"?>
<package xmlns="http://www.idpf.org/2007/opf" version="2.0">
  <metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:title>Old Book</dc:title><meta name="cover" content="img"/></metadata>
  <manifest>
    <item id="ncx" href="toc.ncx" media-type="application/x-dtbncx+xml"/>
    <item id="img" href="cover.png" media-type="image/png"/>
    <item id="a" href="a.html" media-type="application/xhtml+xml"/>
  </manifest>
  <spine toc="ncx"><itemref idref="a"/></spine>
</package>""",
            "OEBPS/toc.ncx" to """<?xml version="1.0"?>
<ncx xmlns="http://www.daisy.org/z3986/2005/ncx/"><navMap>
  <navPoint id="p1"><navLabel><text>Start</text></navLabel><content src="a.html#top"/></navPoint>
</navMap></ncx>""",
            "OEBPS/a.html" to chapter("A", "<p>Hello.</p>"),
        ),
        binary = mapOf("OEBPS/cover.png" to byteArrayOf(9)),
    )
}

class EpubTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun `reads epub3 metadata, spine, cover and nested nav`() {
        val b = Epub.read(TestEpubs.epub3(tmp.newFile("a.epub")))
        assertEquals("吾輩は猫である", b.title)
        assertEquals("夏目 漱石", b.author)
        assertEquals("ja", b.language)
        assertEquals("OEBPS/images/cover art.jpg", b.coverHref)
        assertEquals(listOf("OEBPS/text/ch1.xhtml", "OEBPS/text/ch2.xhtml"), b.spine.map { it.href }) // non-linear kept
        assertEquals(listOf("OEBPS/style/book.css"), b.stylesheets)
        assertEquals(
            listOf(TocEntry("一", 0, null, 0), TocEntry("二", 1, "s2", 0), TocEntry("二の三", 1, "s3", 1)),
            b.toc,
        )
    }

    @Test fun `reads epub2 with ncx and meta cover`() {
        val b = Epub.read(TestEpubs.epub2(tmp.newFile("b.epub")))
        assertEquals("Old Book", b.title)
        assertNull(b.author)
        assertEquals("OEBPS/cover.png", b.coverHref)
        assertEquals(listOf(TocEntry("Start", 0, "top", 0)), b.toc)
    }

    @Test fun `resolves relative and encoded hrefs`() {
        assertEquals("OEBPS/style/a b.css", Epub.resolve("OEBPS/text", "../style/a%20b.css"))
        assertEquals("x.html#f", Epub.resolve("", "./x.html#f"))
        assertEquals("root.html", Epub.resolve("OEBPS", "/root.html"))
    }

    @Test fun `rejects things that are not epubs`() {
        try {
            Epub.read(TestEpubs.zip(tmp.newFile("c.epub"), mapOf("hello.txt" to "hi")))
            fail("expected EpubException")
        } catch (e: EpubException) {
            assertTrue(e.message!!.contains("container.xml"))
        }
    }
}

class LibraryTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun `imports, records position, lists recent first and deletes`() {
        var now = 100L
        val lib = Library(tmp.newFolder("books")) { now }
        val a = lib.import(TestEpubs.epub3(tmp.newFile("a.epub")).inputStream())
        now = 200L
        val b = lib.import(TestEpubs.epub2(tmp.newFile("b.epub")).inputStream())
        assertEquals(listOf(b.id, a.id), lib.books().map { it.id })
        assertTrue(a.hasCover && lib.cover(a.id).readBytes().contentEquals(byteArrayOf(1, 2, 3)))
        assertEquals(2, a.chapters)

        now = 300L
        lib.markOpened(a.id)
        lib.savePosition(a.id, ReadingPosition(1, 42, 0.6))
        // A fresh instance reads the same shelf back from disk.
        val again = Library(File(tmp.root, "books"))
        assertEquals(a.id, again.books().first().id)
        assertEquals(ReadingPosition(1, 42, 0.6), again.book(a.id)!!.position)

        lib.delete(a.id)
        assertEquals(listOf(b.id), lib.books().map { it.id })
        assertFalse(lib.epub(a.id).exists())
    }

    @Test fun `a bad import keeps nothing`() {
        val dir = tmp.newFolder("books")
        val lib = Library(dir)
        try {
            lib.import("not a zip".byteInputStream())
            fail("expected EpubException")
        } catch (_: EpubException) {}
        assertTrue(lib.books().isEmpty())
        assertEquals(emptyList<String>(), dir.listFiles()!!.filter { it.isDirectory }.map { it.name })
    }
}

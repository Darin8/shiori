package app.shiori.book

import org.w3c.dom.Document
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.File
import java.io.InputStream
import java.net.URLDecoder
import java.util.zip.ZipFile
import javax.xml.parsers.DocumentBuilderFactory

class EpubException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** One reading-order document from the OPF spine. [href] is the full path inside the zip. */
data class SpineItem(val href: String, val mediaType: String)

/** A table-of-contents entry, pointing at a spine index (and the fragment inside it, if any). */
data class TocEntry(val title: String, val spineIndex: Int, val fragment: String?, val depth: Int)

data class EpubBook(
    val title: String,
    val author: String?,
    val language: String?,
    /** Full zip path of the cover image, or null. */
    val coverHref: String?,
    val spine: List<SpineItem>,
    val toc: List<TocEntry>,
    /** Every stylesheet in the manifest, in manifest order (ttsu applies them all, combined). */
    val stylesheets: List<String> = emptyList(),
)

/**
 * Minimal EPUB 2/3 reader: container.xml → OPF (metadata, manifest, spine) → nav document (EPUB 3) or NCX (EPUB 2).
 * Plain javax.xml DOM so it runs the same on Android and in JVM unit tests. Non-linear spine items are kept (some
 * Japanese EPUBs mark their whole body non-linear); only non-document items are dropped.
 */
object Epub {
    private const val DC_NS = "http://purl.org/dc/elements/1.1/"

    fun read(file: File): EpubBook = ZipFile(file).use { read(it) }

    fun read(zip: ZipFile): EpubBook {
        fun text(path: String): InputStream =
            zip.getEntry(path)?.let { zip.getInputStream(it) } ?: throw EpubException("Missing $path")

        val container = parse(text("META-INF/container.xml"))
        val opfPath = elements(container, "rootfile").firstOrNull()?.getAttribute("full-path")?.takeIf { it.isNotBlank() }
            ?: throw EpubException("container.xml names no package document")
        val opf = parse(text(opfPath))
        val base = opfPath.substringBeforeLast('/', "")

        data class Item(val id: String, val href: String, val mediaType: String, val properties: Set<String>)
        val manifest = elements(opf, "item").associate { e ->
            val id = e.getAttribute("id")
            id to Item(
                id,
                resolve(base, e.getAttribute("href")),
                e.getAttribute("media-type"),
                e.getAttribute("properties").split(' ').filter { it.isNotBlank() }.toSet(),
            )
        }

        val spineEl = elements(opf, "spine").firstOrNull() ?: throw EpubException("No spine")
        val spine = elements(spineEl, "itemref").mapNotNull { manifest[it.getAttribute("idref")] }
            .filter { it.mediaType == "application/xhtml+xml" || it.mediaType == "text/html" || it.href.endsWith(".xhtml") || it.href.endsWith(".html") }
            .map { SpineItem(it.href, it.mediaType) }
        if (spine.isEmpty()) throw EpubException("The spine has no readable documents")

        val title = dc(opf, "title") ?: File(opfPath).nameWithoutExtension
        val author = dc(opf, "creator")
        val language = dc(opf, "language")

        // EPUB 3: manifest item with properties="cover-image". EPUB 2: <meta name="cover" content="<item id>">.
        val cover = manifest.values.firstOrNull { "cover-image" in it.properties }
            ?: elements(opf, "meta").firstOrNull { it.getAttribute("name") == "cover" }
                ?.getAttribute("content")?.let { manifest[it] }
                ?.takeIf { it.mediaType.startsWith("image/") }
            ?: manifest.values.firstOrNull { it.mediaType.startsWith("image/") && it.id.contains("cover", ignoreCase = true) }

        val spineIndex = spine.withIndex().associate { (i, s) -> s.href to i }
        fun target(href: String): Pair<Int, String?>? {
            val path = href.substringBefore('#')
            val i = spineIndex[path] ?: return null
            return i to href.substringAfter('#', "").ifEmpty { null }
        }

        val nav = manifest.values.firstOrNull { "nav" in it.properties }
        val toc = try {
            when {
                nav != null -> navToc(parse(text(nav.href)), nav.href.substringBeforeLast('/', ""), ::target)
                else -> {
                    val ncxId = spineEl.getAttribute("toc")
                    val ncx = manifest[ncxId] ?: manifest.values.firstOrNull { it.mediaType == "application/x-dtbncx+xml" }
                    if (ncx == null) emptyList() else ncxToc(parse(text(ncx.href)), ncx.href.substringBeforeLast('/', ""), ::target)
                }
            }
        } catch (e: Exception) {
            emptyList() // A broken TOC must not stop the book opening.
        }
        val styles = manifest.values.filter { it.mediaType == "text/css" }.map { it.href }.distinct()
        return EpubBook(title.trim(), author?.trim(), language?.trim(), cover?.href, spine, toc, styles)
    }

    private fun navToc(doc: Document, base: String, target: (String) -> Pair<Int, String?>?): List<TocEntry> {
        val navs = elements(doc, "nav")
        val tocNav = navs.firstOrNull { it.getAttributeNS("http://www.idpf.org/2007/ops", "type") == "toc" || it.getAttribute("epub:type") == "toc" }
            ?: navs.firstOrNull() ?: return emptyList()
        val out = ArrayList<TocEntry>()
        fun walk(ol: Element, depth: Int) {
            for (li in children(ol, "li")) {
                val a = children(li, "a").firstOrNull()
                if (a != null) {
                    val t = target(resolve(base, a.getAttribute("href")))
                    val label = a.textContent.replace(Regex("\\s+"), " ").trim()
                    if (t != null && label.isNotEmpty()) out += TocEntry(label, t.first, t.second, depth)
                }
                children(li, "ol").forEach { walk(it, depth + 1) }
            }
        }
        children(tocNav, "ol").forEach { walk(it, 0) }
        return out
    }

    private fun ncxToc(doc: Document, base: String, target: (String) -> Pair<Int, String?>?): List<TocEntry> {
        val out = ArrayList<TocEntry>()
        fun walk(parent: Element, depth: Int) {
            for (np in children(parent, "navPoint")) {
                val label = elements(np, "text").firstOrNull()?.textContent?.trim().orEmpty()
                val src = children(np, "content").firstOrNull()?.getAttribute("src").orEmpty()
                val t = target(resolve(base, src))
                if (t != null && label.isNotEmpty()) out += TocEntry(label, t.first, t.second, depth)
                walk(np, depth + 1)
            }
        }
        elements(doc, "navMap").firstOrNull()?.let { walk(it, 0) }
        return out
    }

    private fun dc(opf: Document, name: String): String? =
        opf.getElementsByTagNameNS(DC_NS, name).let { if (it.length > 0) it.item(0).textContent else null }
            ?.takeIf { it.isNotBlank() }

    /** [href] (URL-encoded, relative to [base]) as a normalized zip path. */
    fun resolve(base: String, href: String): String {
        val decoded = try { URLDecoder.decode(href.replace("+", "%2B"), "UTF-8") } catch (e: Exception) { href }
        val (path, frag) = decoded.substringBefore('#') to decoded.substringAfter('#', "")
        val parts = ArrayList<String>()
        val joined = if (path.startsWith("/")) path.drop(1) else if (base.isEmpty()) path else "$base/$path"
        for (p in joined.split('/')) {
            when (p) {
                "", "." -> Unit
                ".." -> if (parts.isNotEmpty()) parts.removeAt(parts.size - 1)
                else -> parts += p
            }
        }
        val resolved = parts.joinToString("/")
        return if (frag.isEmpty()) resolved else "$resolved#$frag"
    }

    private fun parse(input: InputStream): Document = input.use {
        val f = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            isValidating = false
            isExpandEntityReferences = false
            // Books ship XHTML with DOCTYPEs; never fetch external DTDs or entities.
            trySet("http://apache.org/xml/features/nonvalidating/load-external-dtd", false)
            trySet("http://xml.org/sax/features/external-general-entities", false)
            trySet("http://xml.org/sax/features/external-parameter-entities", false)
        }
        val builder = f.newDocumentBuilder()
        builder.setEntityResolver { _, _ -> org.xml.sax.InputSource(java.io.StringReader("")) }
        try { builder.parse(it) } catch (e: Exception) { throw EpubException("Malformed XML: ${e.message}", e) }
    }

    private fun DocumentBuilderFactory.trySet(feature: String, value: Boolean) {
        try { setFeature(feature, value) } catch (_: Exception) {}
    }

    /** Descendants by local name, any namespace. */
    private fun elements(root: Node, local: String): List<Element> {
        val list = when (root) {
            is Document -> root.getElementsByTagNameNS("*", local)
            is Element -> root.getElementsByTagNameNS("*", local)
            else -> return emptyList()
        }
        return (0 until list.length).map { list.item(it) as Element }
    }

    private fun children(parent: Element, local: String): List<Element> {
        val out = ArrayList<Element>()
        var c = parent.firstChild
        while (c != null) {
            if (c is Element && (c.localName ?: c.nodeName) == local) out += c
            c = c.nextSibling
        }
        return out
    }

}

// Adapted from PlayTranslate (github.com/dominostars/playtranslate, commit 8129740, GPL-3.0):
// OnDeviceLlmDownloader.runMultiFile and LanguagePackStore.safeSwap, without PlayTranslate's language-pack plumbing.
package app.shiori.translate

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.security.DigestOutputStream
import java.security.MessageDigest
import java.util.zip.GZIPInputStream

/**
 * Downloads a [ModelPack] and installs it:
 *
 * 1. Each file downloads to `<dir>.tmp/<name>.partial` (resumed with a Range request after an interruption).
 * 2. It is unpacked (gunzip, if the catalog says so) while being hashed into `<name>.raw`; size and SHA-256 must
 *    match the catalog.
 * 3. The verified file is renamed to `<name>` inside the `.tmp` folder. A later retry re-hashes and keeps it.
 * 4. The `.sentinel` (aggregate hash) is written inside `.tmp`, then `.tmp` is renamed to the final folder, so the
 *    final folder never holds files without a sentinel or a sentinel without files.
 */
class ModelDownloader(
    private val http: Http = UrlConnectionHttp,
    private val freeBytes: (File) -> Long = { it.usableSpace },
) {
    /** [done] and [total] are installed bytes, so the bar matches the size shown next to the model. */
    data class Progress(val done: Long, val total: Long)

    sealed interface Outcome {
        data object Success : Outcome
        data class NotEnoughSpace(val neededBytes: Long, val freeBytes: Long) : Outcome
        data class Failed(val reason: String, val cause: Throwable? = null) : Outcome
        data object Cancelled : Outcome
    }

    /** Opens [url] from byte [from] (0 = whole file). */
    fun interface Http {
        fun open(url: String, from: Long): Response
    }

    /** [partial] is true for a 206 (append to what we have); [length] is the body length or -1. */
    class Response(val code: Int, val body: InputStream?, val partial: Boolean, val length: Long)

    suspend fun install(pack: ModelPack, onProgress: (Progress) -> Unit = {}): Outcome = withContext(Dispatchers.IO) {
        val tmpDir = pack.tmpDir
        for (f in pack.files) {
            if (f.size <= 0 || !SHA_HEX.matches(f.sha256) || f.name.isBlank() || f.name.contains('/') || f.name.contains('\\') || f.name.startsWith(".")) {
                return@withContext Outcome.Failed("Bad catalog entry for ${f.name} in ${pack.key}")
            }
        }

        // Peak use per file is the downloaded copy plus the unpacked one; budget what is left plus 50 MB.
        val already = pack.files.sumOf { f -> if (File(tmpDir, f.name).length() == f.size) f.size else 0L }
        val needed = pack.size - already + HEADROOM
        tmpDir.parentFile?.mkdirs()
        val free = freeBytes(tmpDir.parentFile!!)
        if (free < needed) return@withContext Outcome.NotEnoughSpace(needed, free)
        tmpDir.mkdirs()

        var done = 0L
        try {
            for (f in pack.files) {
                val verified = File(tmpDir, f.name)
                if (verified.length() == f.size && sha256(verified).equals(f.sha256, ignoreCase = true)) {
                    done += f.size
                    onProgress(Progress(done, pack.size))
                    continue
                }
                verified.delete()

                val partial = File(tmpDir, "${f.name}.partial")
                val base = done
                download(f.url, partial) { received, length ->
                    val share = if (length > 0) (f.size * (received.toDouble() / length)).toLong().coerceAtMost(f.size) else 0L
                    onProgress(Progress(base + share, pack.size))
                }
                currentCoroutineContext().ensureActive()

                val raw = File(tmpDir, "${f.name}.raw")
                val (size, sha) = try {
                    unpackAndHash(partial, raw, f.gzip)
                } catch (e: Exception) {
                    partial.delete(); raw.delete()
                    return@withContext Outcome.Failed("Could not unpack ${f.name}: ${e.message}", e)
                }
                partial.delete()
                if (size != f.size || !sha.equals(f.sha256, ignoreCase = true)) {
                    raw.delete()
                    return@withContext Outcome.Failed("${f.name} did not match its checksum")
                }
                if (!raw.renameTo(verified)) return@withContext Outcome.Failed("Could not save ${f.name}")
                done += f.size
                onProgress(Progress(done, pack.size))
            }

            File(tmpDir, ModelPack.SENTINEL).writeText(pack.aggregateSha256)
            currentCoroutineContext().ensureActive()
            swap(tmpDir, pack.dir)
            Outcome.Success
        } catch (e: CancellationException) {
            Outcome.Cancelled
        } catch (e: Exception) {
            // Keep partial files: the next attempt resumes.
            Outcome.Failed(e.message ?: e.javaClass.simpleName, e)
        }
    }

    private suspend fun download(url: String, dest: File, onBytes: (Long, Long) -> Unit) {
        val from = if (dest.exists()) dest.length() else 0L
        val r = http.open(url, from)
        if (r.code == 416) { r.body?.close(); return } // Already have every byte; the checksum decides.
        val body = r.body ?: error("HTTP ${r.code} for $url")
        body.use { input ->
            if (r.code != 200 && r.code != 206) error("HTTP ${r.code} for $url")
            val append = r.partial && from > 0
            val total = if (r.length >= 0) r.length + (if (append) from else 0L) else -1L
            var received = if (append) from else 0L
            java.io.FileOutputStream(dest, append).use { out ->
                val buf = ByteArray(BUFFER)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    received += n
                    onBytes(received, total)
                }
            }
        }
    }

    private fun unpackAndHash(src: File, dest: File, gzip: Boolean): Pair<Long, String> {
        val md = MessageDigest.getInstance("SHA-256")
        var size = 0L
        val input = src.inputStream().buffered().let { if (gzip) GZIPInputStream(it, BUFFER) else it }
        input.use { i ->
            DigestOutputStream(dest.outputStream().buffered(), md).use { out ->
                val buf = ByteArray(BUFFER)
                while (true) {
                    val n = i.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    size += n
                }
            }
        }
        return size to hex(md.digest())
    }

    companion object {
        private const val BUFFER = 64 * 1024
        private const val HEADROOM = 50L * 1024 * 1024
        private val SHA_HEX = Regex("^[0-9a-fA-F]{64}$")

        fun sha256(f: File): String {
            val md = MessageDigest.getInstance("SHA-256")
            f.inputStream().use { i ->
                val buf = ByteArray(BUFFER)
                while (true) { val n = i.read(buf); if (n < 0) break; md.update(buf, 0, n) }
            }
            return hex(md.digest())
        }

        private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }

        /** Moves the old install aside, renames tmp into place, and restores the old one if that fails. */
        internal fun swap(tmpDir: File, finalDir: File) {
            check(tmpDir.isDirectory && !tmpDir.listFiles().isNullOrEmpty()) { "Nothing to install in $tmpDir" }
            val old = File(finalDir.parentFile, "${finalDir.name}.old")
            old.deleteRecursively()
            if (finalDir.exists() && !finalDir.renameTo(old)) {
                finalDir.copyRecursively(old, overwrite = true); finalDir.deleteRecursively()
            }
            if (!tmpDir.renameTo(finalDir)) {
                try {
                    tmpDir.copyRecursively(finalDir, overwrite = true); tmpDir.deleteRecursively()
                } catch (e: Exception) {
                    if (old.exists() && !finalDir.exists()) old.renameTo(finalDir)
                    throw e
                }
            }
            old.deleteRecursively()
        }

        /**
         * Plain HttpURLConnection, following redirects (Hugging Face redirects every file to its CDN). Asks for
         * identity encoding: Mozilla's files are already gzip, and we gunzip them ourselves.
         */
        val UrlConnectionHttp = Http { url, from ->
            var target = url
            var conn: HttpURLConnection
            var hops = 0
            while (true) {
                conn = URI(target).toURL().openConnection() as HttpURLConnection
                conn.instanceFollowRedirects = false
                conn.connectTimeout = 15_000
                conn.readTimeout = 30_000
                conn.setRequestProperty("Accept-Encoding", "identity")
                if (from > 0) conn.setRequestProperty("Range", "bytes=$from-")
                val code = conn.responseCode
                val location = conn.getHeaderField("Location")
                // Java won't follow https→https redirects across hosts on its own; do it by hand, relative or absolute.
                if (code in 300..399 && location != null && hops++ < 5) {
                    conn.disconnect()
                    target = URI(target).resolve(location).toString()
                    continue
                }
                break
            }
            val code = conn.responseCode
            Response(code, if (code in 200..299) conn.inputStream else conn.errorStream, code == 206, conn.contentLengthLong)
        }
    }
}

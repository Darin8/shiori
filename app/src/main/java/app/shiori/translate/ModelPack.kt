package app.shiori.translate

import java.io.File
import java.security.MessageDigest

/** One downloadable file: where it comes from and what it must be once unpacked. */
data class ModelFile(val name: String, val url: String, val gzip: Boolean, val size: Long, val sha256: String)

/**
 * A model that downloads as a set of files into one folder ([dir]): a Firefox Translations direction, or an
 * on-device LLM. Installed means the folder's `.sentinel` holds [aggregateSha256], which [ModelDownloader] writes
 * only after every file is verified. Any change to the file list makes the old sentinel stale.
 */
data class ModelPack(val key: String, val dir: File, val files: List<ModelFile>) {
    /** Bytes on disk once installed. */
    val size: Long get() = files.sumOf { it.size }

    val aggregateSha256: String get() = aggregate(files)

    /** Where a download is staged before it is renamed into [dir]. */
    val tmpDir: File get() = File(dir.parentFile, "${dir.name}.tmp")

    fun isInstalled(): Boolean =
        runCatching { File(dir, SENTINEL).readText().trim().equals(aggregateSha256, ignoreCase = true) }.getOrDefault(false)

    /** Removes the installed files and any half-finished download. */
    fun delete(): Boolean =
        (!dir.exists() || dir.deleteRecursively()) && (!tmpDir.exists() || tmpDir.deleteRecursively())

    companion object {
        const val SENTINEL = ".sentinel"

        /** PlayTranslate's MultiFileSha format: sorted by name, "name:sha256\n" per file, UTF-8. */
        fun aggregate(files: List<ModelFile>): String {
            val md = MessageDigest.getInstance("SHA-256")
            files.sortedBy { it.name }.forEach { md.update("${it.name}:${it.sha256.lowercase()}\n".toByteArray(Charsets.UTF_8)) }
            return md.digest().joinToString("") { "%02x".format(it) }
        }
    }
}

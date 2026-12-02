package app.shiori.translate

import java.io.File

/**
 * Earlier versions downloaded on-device translation models into `noBackupFilesDir/models` (several GB). Those models
 * are gone, so the folder is deleted once at start-up.
 */
object ModelCleanup {
    /** Deletes `<parent>/models` if it exists and returns the number of bytes freed (0 when there was nothing). */
    fun deleteDownloadedModels(parent: File): Long {
        val dir = File(parent, "models")
        if (!dir.exists()) return 0
        val bytes = dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        dir.deleteRecursively()
        return bytes
    }
}

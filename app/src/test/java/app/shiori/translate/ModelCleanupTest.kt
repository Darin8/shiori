package app.shiori.translate

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ModelCleanupTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun deletesModelsFolderAndCountsBytes() {
        val models = File(tmp.root, "models").also { it.mkdirs() }
        File(models, "a/b").mkdirs()
        File(models, "x.bin").writeBytes(ByteArray(100))
        File(models, "a/b/y.bin").writeBytes(ByteArray(50))
        File(tmp.root, "keep.txt").writeText("keep")
        assertEquals(150L, ModelCleanup.deleteDownloadedModels(tmp.root))
        assertFalse(models.exists())
        assertTrue(File(tmp.root, "keep.txt").exists())
    }

    @Test fun nothingToDelete() {
        assertEquals(0L, ModelCleanup.deleteDownloadedModels(tmp.root))
    }
}

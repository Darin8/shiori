package app.shiori.translate.bergamot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BergamotModelManagerTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun file(name: String) = """{"name":"$name","url":"https://x/$name.gz","gzip":true,"size":10,"sha256":"${name.hashCode()}"}"""

    private val catalog = BergamotCatalog.parse(
        """{"version":1,"directions":{
          "ja-en":{"files":[${file("model.jaen.intgemm.alphas.bin")},${file("vocab.jaen.spm")},${file("lex.50.50.jaen.s2t.bin")}]},
          "en-ja":{"files":[${file("model.enja.intgemm.alphas.bin")},${file("srcvocab.enja.spm")},${file("trgvocab.enja.spm")},${file("lex.50.50.enja.s2t.bin")}]},
          "en-es":{"arch":{"encoderLayers":12,"decoderLayers":2,"feedForwardDepth":2,"numHeads":8},
                   "files":[${file("model.enes.intgemm.alphas.bin")},${file("vocab.enes.spm")},${file("lex.50.50.enes.s2t.bin")}]}}}""",
    )

    private fun install(m: BergamotModelManager, direction: String, sentinel: String? = null) {
        val dir = m.directionDir(direction).apply { mkdirs() }
        val entry = catalog.directions.getValue(direction)
        entry.files.forEach { File(dir, it.name).writeText("x") }
        File(dir, BergamotModelManager.SENTINEL).writeText(sentinel ?: entry.aggregateSha256)
    }

    @Test fun directionsUseEnglishPivot() {
        val m = BergamotModelManager(tmp.root, catalog)
        assertEquals(listOf("ja-en"), m.requiredDirections("ja", "en"))
        assertEquals(listOf("ja-en", "en-es"), m.requiredDirections("ja", "es"))
        assertEquals(listOf("ja-en", "en-es"), m.requiredDirections("ja", "es-MX"))
        assertNull(m.requiredDirections("ja", "fr")) // no en-fr in this catalog
        assertNull(m.requiredDirections("ja", "ja"))
    }

    @Test fun installedOnlyWithMatchingSentinel() {
        val m = BergamotModelManager(tmp.root, catalog)
        assertFalse(m.isInstalled("ja", "en"))
        install(m, "ja-en", sentinel = "stale")
        assertFalse(m.isInstalled("ja", "en"))
        assertNull(m.filesFor("ja-en"))
        install(m, "ja-en")
        assertTrue(m.isInstalled("ja", "en"))
        assertFalse(m.isInstalled("ja", "es")) // pivot needs en-es too
        install(m, "en-es")
        assertTrue(m.isInstalled("ja", "es"))
    }

    @Test fun resolvesSharedAndSplitVocabsAndArch() {
        val m = BergamotModelManager(tmp.root, catalog)
        install(m, "ja-en"); install(m, "en-ja"); install(m, "en-es")

        val jaEn = m.filesFor("ja-en")
        assertNotNull(jaEn); jaEn!!
        assertTrue(jaEn.vocabPath.endsWith("vocab.jaen.spm"))
        assertEquals("", jaEn.targetVocabPath)
        assertEquals(6, jaEn.encoderLayers); assertEquals(4, jaEn.decoderLayers)

        val enJa = m.filesFor("en-ja")!!
        assertTrue(enJa.vocabPath.endsWith("srcvocab.enja.spm"))
        assertTrue(enJa.targetVocabPath.endsWith("trgvocab.enja.spm"))

        assertEquals(12, m.filesFor("en-es")!!.encoderLayers)
    }

    @Test fun deleteRemovesDirection() {
        val m = BergamotModelManager(tmp.root, catalog)
        install(m, "ja-en")
        assertTrue(m.deleteDirection("ja-en"))
        assertFalse(m.isInstalled("ja", "en"))
        assertFalse(m.directionDir("ja-en").exists())
    }

    @Test fun aggregateHashChangesWithAnyFile() {
        val a = catalog.directions.getValue("ja-en")
        val b = a.copy(files = a.files.map { if (it.name.startsWith("lex")) it.copy(sha256 = "other") else it })
        assertTrue(a.aggregateSha256 != b.aggregateSha256)
        assertEquals(30L, a.size)
    }
}

// Adapted from PlayTranslate (github.com/dominostars/playtranslate, commit 8129740, GPL-3.0):
// translation/bergamot/BergamotModelManager.kt and BergamotModel.kt. Same directions, English-pivot rule, file
// patterns and base-memory defaults; reads Shiori's own catalog (BergamotCatalog) instead of PlayTranslate's langpacks.
package app.shiori.translate.bergamot

import java.io.File

/**
 * On-disk files and architecture for one direction's model. [targetVocabPath] is empty for the usual shared vocab
 * (`vocab.*.spm`); en→ja/zh/ko ship split `srcvocab` + `trgvocab`, and the target half is used for decoding.
 */
data class BergamotModelFiles(
    val direction: String,
    val modelPath: String,
    val vocabPath: String,
    val targetVocabPath: String,
    val shortlistPath: String,
    val encoderLayers: Int,
    val decoderLayers: Int,
    val feedForwardDepth: Int,
    val numHeads: Int,
)

/**
 * Which model directions a language pair needs, and whether they are installed.
 *
 * Mozilla trains only xx↔English, so ja→es is two hops (ja-en, then en-es); the engine runs both natively.
 * Models live in `<root>/bergamot-<direction>/` (root is `noBackupFilesDir/models`). A direction counts as installed
 * only when its `.sentinel` holds the catalog's aggregate hash, so a catalog update forces a fresh download instead
 * of loading mismatched files (which gives fluent garbage).
 */
class BergamotModelManager(private val root: File, private val catalog: BergamotCatalog) {

    /** Mozilla codes have no region or script: zh-Hans → zh, pt-BR → pt. */
    private fun mozilla(code: String) = code.lowercase().substringBefore('-')

    /** Directions for [source]→[target]: one for a direct pair, two for an English pivot, null if unsupported. */
    fun requiredDirections(source: String, target: String): List<String>? {
        val s = mozilla(source)
        val t = mozilla(target)
        if (s == t) return null
        val dirs = when {
            s == "en" -> listOf("en-$t")
            t == "en" -> listOf("$s-en")
            else -> listOf("$s-en", "en-$t")
        }
        return dirs.takeIf { d -> d.all { it in catalog.directions } }
    }

    fun supportsPair(source: String, target: String) = requiredDirections(source, target) != null

    fun isInstalled(source: String, target: String): Boolean =
        requiredDirections(source, target)?.all { isDirectionInstalled(it) } ?: false

    fun directionDir(direction: String) = File(root, "$PREFIX$direction")

    fun isDirectionInstalled(direction: String): Boolean {
        val entry = catalog.directions[direction] ?: return false
        val sentinel = File(directionDir(direction), SENTINEL)
        return runCatching { sentinel.readText().trim().equals(entry.aggregateSha256, ignoreCase = true) }.getOrDefault(false)
    }

    /** Files and architecture for an installed direction, or null if it is not fully installed. */
    fun filesFor(direction: String): BergamotModelFiles? {
        if (!isDirectionInstalled(direction)) return null
        val dir = directionDir(direction)
        fun find(re: Regex) = dir.listFiles { f -> re.matches(f.name) }?.firstOrNull()
        val model = find(MODEL_RE) ?: return null
        val shortlist = find(SHORTLIST_RE) ?: return null
        val shared = find(VOCAB_RE)
        val src = find(SRCVOCAB_RE)
        val trg = find(TRGVOCAB_RE)
        val (vocab, targetVocab) = when {
            shared != null -> shared.absolutePath to ""
            src != null && trg != null -> src.absolutePath to trg.absolutePath
            else -> return null
        }
        val arch = catalog.directions[direction]?.arch?.takeIf {
            it.encoderLayers > 0 && it.decoderLayers > 0 && it.feedForwardDepth > 0 && it.numHeads > 0
        }
        return BergamotModelFiles(
            direction = direction,
            modelPath = model.absolutePath,
            vocabPath = vocab,
            targetVocabPath = targetVocab,
            shortlistPath = shortlist.absolutePath,
            encoderLayers = arch?.encoderLayers ?: BASE_MEMORY_ENCODER_LAYERS,
            decoderLayers = arch?.decoderLayers ?: BASE_MEMORY_DECODER_LAYERS,
            feedForwardDepth = arch?.feedForwardDepth ?: BASE_MEMORY_FFN_DEPTH,
            numHeads = arch?.numHeads ?: BASE_MEMORY_NUM_HEADS,
        )
    }

    /** Removes a direction's files (and any half-finished download). The caller evicts the loaded model. */
    fun deleteDirection(direction: String): Boolean {
        val dir = directionDir(direction)
        val tmp = File(root, "$PREFIX$direction.tmp")
        return (!dir.exists() || dir.deleteRecursively()) && (!tmp.exists() || tmp.deleteRecursively())
    }

    companion object {
        const val PREFIX = "bergamot-"
        const val SENTINEL = ".sentinel"

        /** Firefox Translations "base-memory": 6 encoder layers, 4 decoder layers, FFN depth 2, 8 heads. */
        const val BASE_MEMORY_ENCODER_LAYERS = 6
        const val BASE_MEMORY_DECODER_LAYERS = 4
        const val BASE_MEMORY_FFN_DEPTH = 2
        const val BASE_MEMORY_NUM_HEADS = 8

        private val MODEL_RE = Regex("""model\..*\.intgemm\.alphas\.bin""")
        // Anchored (matches()), so "srcvocab.x.spm" does not match the shared-vocab pattern.
        private val VOCAB_RE = Regex("""vocab\..*\.spm""")
        private val SRCVOCAB_RE = Regex("""srcvocab\..*\.spm""")
        private val TRGVOCAB_RE = Regex("""trgvocab\..*\.spm""")
        private val SHORTLIST_RE = Regex("""lex\..*\.bin""")
    }
}

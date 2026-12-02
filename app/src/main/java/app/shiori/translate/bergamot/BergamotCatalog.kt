package app.shiori.translate.bergamot

import android.content.Context
import app.shiori.translate.ModelFile
import app.shiori.translate.ModelPack
import org.json.JSONObject

/**
 * The Firefox Translations models Shiori can download, bundled as `assets/translate/bergamot-catalog.json`.
 * Every file comes from Mozilla's public bucket (the `models.json` manifest), never PlayTranslate's CDN.
 *
 * ```
 * { "version": 1,
 *   "directions": {
 *     "ja-en": {
 *       "arch": { "encoderLayers": 6, "decoderLayers": 4, "feedForwardDepth": 2, "numHeads": 8 },   // optional
 *       "files": [ { "name": "model.jaen.intgemm.alphas.bin", "url": "https://…/model.jaen.intgemm.alphas.bin.gz",
 *                    "gzip": true, "size": 17140899, "sha256": "<of the uncompressed file>" }, … ] } } }
 * ```
 */
data class BergamotCatalog(val directions: Map<String, Direction>) {

    data class Direction(val key: String, val files: List<ModelFile>, val arch: Arch?) {
        /** Bytes on disk once installed (uncompressed). */
        val size: Long get() = files.sumOf { it.size }

        /** See [ModelPack.aggregate]: the sentinel value a verified install writes. */
        val aggregateSha256: String get() = ModelPack.aggregate(files)
    }

    data class Arch(val encoderLayers: Int, val decoderLayers: Int, val feedForwardDepth: Int, val numHeads: Int)

    companion object {
        const val ASSET = "translate/bergamot-catalog.json"
        val EMPTY = BergamotCatalog(emptyMap())

        fun parse(json: String): BergamotCatalog {
            val dirs = JSONObject(json).optJSONObject("directions") ?: return EMPTY
            val out = LinkedHashMap<String, Direction>()
            for (key in dirs.keys()) {
                val d = dirs.getJSONObject(key)
                val files = d.getJSONArray("files").let { arr ->
                    (0 until arr.length()).map { i ->
                        val f = arr.getJSONObject(i)
                        ModelFile(
                            name = f.getString("name"),
                            url = f.getString("url"),
                            gzip = f.optBoolean("gzip", false),
                            size = f.getLong("size"),
                            sha256 = f.getString("sha256"),
                        )
                    }
                }
                val arch = d.optJSONObject("arch")?.let {
                    Arch(it.getInt("encoderLayers"), it.getInt("decoderLayers"), it.getInt("feedForwardDepth"), it.getInt("numHeads"))
                }
                out[key] = Direction(key, files, arch)
            }
            return BergamotCatalog(out)
        }

        /** The bundled catalog, or [EMPTY] when the asset is missing (nothing to download yet). */
        fun load(context: Context): BergamotCatalog =
            runCatching { context.assets.open(ASSET).bufferedReader().use { parse(it.readText()) } }.getOrDefault(EMPTY)
    }
}

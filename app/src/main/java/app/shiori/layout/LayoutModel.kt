package app.shiori.layout

/*
 * Minimal stand-ins for the PlayTranslate types that FlowGraphStrategy and CharClassCoverage read, so those two files
 * stay byte-for-byte ports. Pure JVM: no android.graphics.Rect, whose methods are stubs in plain unit tests.
 */

/** Integer rectangle with android.graphics.Rect's accessors (frame pixels). */
data class Rect(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    fun width() = right - left
    fun height() = bottom - top
}

/** PlayTranslate's OcrBox, reduced to the upright bounds the grouper reads. */
data class RegionBox(val bounds: Rect)

enum class TextOrientation { HORIZONTAL, VERTICAL }

/** One OCR line going into grouping. [index] points back to the caller's line list (-1 when unused). */
data class RecognizedRegion(
    val text: String,
    val box: RegionBox,
    val orientation: TextOrientation,
    val index: Int = -1,
)

/** Per-call inputs for a grouping strategy (PlayTranslate's GroupingContext). */
data class GroupingContext(
    val sourceLang: String,
    /** Full frame width in the regions' coordinates; 0 = unknown (disables the list split). */
    val screenshotWidthInRegionSpace: Float,
    val rtl: Boolean,
    val spacedScript: Boolean,
    val logDecisions: Boolean,
)

/** A proposed block. [parentLeft]/[parentRight] pin an exploded list row to its stack's edges. */
data class ProposedGroup(
    val regions: List<RecognizedRegion>,
    val parentLeft: Int? = null,
    val parentRight: Int? = null,
)

interface GroupingStrategy {
    val name: String
    fun group(regions: List<RecognizedRegion>, ctx: GroupingContext): List<ProposedGroup>
}

/** Decision log sink for `logDecisions = true` (debug and tests). */
@Volatile internal var layoutLog: (String) -> Unit = {}

/** PlayTranslate's LayoutAnalyzer.isSourceLangChar for the languages Shiori can meet. */
internal object SourceScript {
    fun isSourceLangChar(c: Char, sourceLang: String): Boolean = when (sourceLang) {
        "ja" -> c in '぀'..'ゟ' || c in '゠'..'ヿ' || c in '一'..'鿿' || c in '㐀'..'䶿' || c in '･'..'ﾟ'
        "zh", "zh-TW" -> c in '一'..'鿿' || c in '㐀'..'䶿'
        "ko" -> c in '가'..'힯' || c in 'ᄀ'..'ᇿ' || c in '㄰'..'㆏'
        // Latin-script languages, as PlayTranslate's language profiles define them (A–Z, a–z, Latin-1 letters).
        "en", "es", "fr", "de", "it", "pt", "nl", "vi", "id" -> c in 'A'..'Z' || c in 'a'..'z' || c in 'À'..'ÿ'
        else -> c.code > 0x007F
    }
}

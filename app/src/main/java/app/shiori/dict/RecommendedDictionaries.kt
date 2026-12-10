package app.shiori.dict

/** A dictionary Shiori offers to download from its upstream project. Nothing is bundled. */
data class RecommendedDictionary(
    val title: String,
    val description: String,
    val url: String,
    /** The dictionary's index.json title without its release-date stamp. */
    val identity: String,
    val sizeMb: Int,
    val licence: String,
) {
    /** True when an installed dictionary titled [installedTitle] is this one, whatever release it came from. */
    fun matchesInstalled(installedTitle: String): Boolean = dictionaryIdentity(installedTitle) == identity
}

private val STAMP = Regex("""\s*\[[^\]]*]\s*$""")

/** "Jitendex.org [2026-10-03]" becomes "Jitendex.org". Comparison with an identity is case-sensitive. */
fun dictionaryIdentity(title: String): String = title.replace(STAMP, "")

/** Same sources as PlayTranslate's Recommended list, plus JMdict. The URLs are rebuilt upstream, so they are mutable. */
val RECOMMENDED_DICTIONARIES = listOf(
    RecommendedDictionary(
        "Jitendex.org", "Japanese-English dictionary with example sentences and usage notes.",
        "https://github.com/stephenmk/stephenmk.github.io/releases/latest/download/jitendex-yomitan.zip",
        "Jitendex.org", 39, "CC BY-SA 4.0, stephenmk",
    ),
    RecommendedDictionary(
        "JMdict (English)", "Japanese-English dictionary from the EDRDG, one entry per meaning.",
        "https://github.com/yomidevs/jmdict-yomitan/releases/latest/download/JMdict_english.zip",
        "JMdict", 16, "EDRDG licence (CC BY-SA 4.0)",
    ),
    RecommendedDictionary(
        "JMnedict", "Japanese proper names dictionary (EDRDG).",
        "https://github.com/yomidevs/jmdict-yomitan/releases/latest/download/JMnedict.zip",
        "JMnedict", 11, "EDRDG licence (CC BY-SA 4.0)",
    ),
    RecommendedDictionary(
        "Jiten", "Dictionary based on frequency data of all media from jiten.moe",
        "https://api.jiten.moe/api/frequency-list/download",
        "Jiten", 8, "Data from jiten.moe",
    ),
    RecommendedDictionary(
        "Kanjium Pitch Accents", "Pitch accent patterns, shown beside the reading in the entry.",
        "https://github.com/toasted-nutbread/yomichan-pitch-accent-dictionary/releases/download/1.0.0/kanjium_pitch_accents.zip",
        "Kanjium Pitch Accents", 1, "Data from the Kanjium database, Uros Ozvatic",
    ),
    RecommendedDictionary(
        "KANJIDIC (English)", "Kanji meanings, readings, stroke counts and school grades, shown on the entry page.",
        "https://github.com/yomidevs/jmdict-yomitan/releases/latest/download/KANJIDIC_english.zip",
        "KANJIDIC", 1, "EDRDG licence (CC BY-SA 4.0)",
    ),
    // KanjiVG has no stable "latest" asset: its file names carry the release date, so this URL names a release.
    RecommendedDictionary(
        "KanjiVG stroke order", "Stroke order diagrams for the kanji on the entry page. Stroke order: KanjiVG, CC BY-SA 3.0.",
        "https://github.com/KanjiVG/kanjivg/releases/download/r20260714/kanjivg-20260714-main.zip",
        KANJIVG_TITLE, 13, "CC BY-SA 3.0, Ulrich Apel (KanjiVG)",
    ),
)

/** The recommended dictionaries that none of [installedTitles] matches. */
fun notInstalled(installedTitles: List<String>): List<RecommendedDictionary> =
    RECOMMENDED_DICTIONARIES.filter { r -> installedTitles.none { r.matchesInstalled(it) } }

private const val MB = 1_000_000L

/** "12 / 39 MB", or "12 MB" when the server sent no length. */
fun formatProgress(done: Long, total: Long): String =
    if (total > 0) "${done / MB} / ${(total + MB - 1) / MB} MB" else "${done / MB} MB"

package app.shiori.dict

import app.shiori.overlay.glossarySenses

/** The conjugation pattern of a verb or i-adjective. */
enum class ConjugationClass { ICHIDAN, GODAN, GODAN_IKU, GODAN_ARU, GODAN_U_SPECIAL, GODAN_HONORIFIC, KURU, SURU, ADJ_I, ADJ_II }

/** One form with its plain and polite spelling; null where the form has none (or does not exist for this word). */
data class ConjugationRow(val label: String, val plain: String?, val polite: String?)

/**
 * The class of a headword from its Yomitan rules and JMdict part-of-speech tags, or null when it neither conjugates as a
 * verb nor as an i-adjective. A generic `v5` rule falls back to the headword's last kana for the row of the godan verb.
 */
fun conjugationClass(word: String, rules: Set<String>, tags: Collection<String>): ConjugationClass? {
    val all = rules + tags
    return when {
        "adj-ix" in all -> ConjugationClass.ADJ_II
        "adj-i" in all -> if (word.endsWith("いい")) ConjugationClass.ADJ_II else ConjugationClass.ADJ_I
        "vk" in all && (word.endsWith("来る") || word.endsWith("くる")) -> ConjugationClass.KURU
        all.any { it == "vs" || it == "vs-i" || it == "vs-s" } && word.endsWith("する") -> ConjugationClass.SURU
        "v1" in all || "v1-s" in all -> if (word.endsWith("る")) ConjugationClass.ICHIDAN else null
        "v5k-s" in all -> ConjugationClass.GODAN_IKU
        "v5r-i" in all -> ConjugationClass.GODAN_ARU
        "v5u-s" in all -> ConjugationClass.GODAN_U_SPECIAL
        "v5aru" in all -> ConjugationClass.GODAN_HONORIFIC
        all.any { it.startsWith("v5") } -> when {
            word.lastOrNull()?.let { it in GODAN } != true -> null
            word.endsWith("行く") -> ConjugationClass.GODAN_IKU
            word in setOf("ある", "有る", "在る") -> ConjugationClass.GODAN_ARU
            else -> ConjugationClass.GODAN
        }
        else -> null
    }
}

/** Endings of a godan verb: stems before ない, ます, e-row, おう, and the te/ta stem with its voicing. */
private class GodanEnding(val a: String, val i: String, val e: String, val o: String, val te: String, val ta: String)

private val GODAN = mapOf(
    'う' to GodanEnding("わ", "い", "え", "お", "って", "った"),
    'く' to GodanEnding("か", "き", "け", "こ", "いて", "いた"),
    'ぐ' to GodanEnding("が", "ぎ", "げ", "ご", "いで", "いだ"),
    'す' to GodanEnding("さ", "し", "せ", "そ", "して", "した"),
    'つ' to GodanEnding("た", "ち", "て", "と", "って", "った"),
    'ぬ' to GodanEnding("な", "に", "ね", "の", "んで", "んだ"),
    'ぶ' to GodanEnding("ば", "び", "べ", "ぼ", "んで", "んだ"),
    'む' to GodanEnding("ま", "み", "め", "も", "んで", "んだ"),
    'る' to GodanEnding("ら", "り", "れ", "ろ", "って", "った"),
)

/** Every form of one word; the stems are what changes, the rest is shared by the classes. */
private class Forms(
    val nonPast: String,
    val negative: String?,
    val past: String,
    val te: String,
    val masuStem: String,
    val potential: String?,
    val passive: String?,
    val causative: String?,
    val volitional: String,
    val imperative: String?,
    val conditionalBa: String,
) {
    val pastNegative: String? = negative?.let { it.dropLast(1) + "かった" }
    val tara: String = past + "ら"
}

private fun ichidanForms(word: String): Forms {
    val stem = word.dropLast(1)
    return Forms(
        word, stem + "ない", stem + "た", stem + "て", stem,
        stem + "られる", stem + "られる", stem + "させる", stem + "よう", stem + "ろ", stem + "れば",
    )
}

private fun godanForms(word: String, cls: ConjugationClass): Forms {
    val stem = word.dropLast(1)
    val g = GODAN.getValue(word.last())
    var te = g.te
    var ta = g.ta
    when (cls) {
        ConjugationClass.GODAN_IKU -> { te = "って"; ta = "った" }
        ConjugationClass.GODAN_U_SPECIAL -> { te = "うて"; ta = "うた" }
        else -> Unit
    }
    val honorific = cls == ConjugationClass.GODAN_HONORIFIC
    val aru = cls == ConjugationClass.GODAN_ARU
    return Forms(
        nonPast = word,
        negative = if (aru) "ない" else stem + g.a + "ない",
        past = stem + ta,
        te = stem + te,
        masuStem = stem + if (honorific) "い" else g.i,
        potential = if (aru) null else stem + g.e + "る",
        passive = if (aru) null else stem + g.a + "れる",
        causative = if (aru) null else stem + g.a + "せる",
        volitional = stem + g.o + "う",
        imperative = if (aru) null else stem + if (honorific) "い" else g.e,
        conditionalBa = stem + g.e + "ば",
    )
}

private fun kuruForms(word: String): Forms {
    val kanji = word.endsWith("来る")
    val prefix = word.dropLast(2)
    fun k(reading: String, kanjiForm: String = "来") = prefix + if (kanji) kanjiForm else reading
    return Forms(
        word, k("こ") + "ない", k("き") + "た", k("き") + "て", k("き"),
        k("こ") + "られる", k("こ") + "られる", k("こ") + "させる", k("こ") + "よう", k("こ") + "い", k("く") + "れば",
    )
}

private fun suruForms(word: String): Forms {
    val prefix = word.dropLast(2)
    return Forms(
        word, prefix + "しない", prefix + "した", prefix + "して", prefix + "し",
        prefix + "できる", prefix + "される", prefix + "させる", prefix + "しよう", prefix + "しろ", prefix + "すれば",
    )
}

private fun polite(masuStem: String, ending: String) = masuStem + ending

/** Potential, passive and causative forms all end in る like an ichidan verb, so their polite form is built the same way. */
private fun politeOfDerived(form: String?): String? = form?.dropLast(1)?.plus("ます")

/**
 * Plain and polite forms of [word] in class [cls]. For an adjective the verbal rows (potential, passive, causative,
 * volitional, imperative) are left out. A verb's te-form has no polite counterpart.
 */
fun conjugate(word: String, cls: ConjugationClass): List<ConjugationRow> =
    if (cls == ConjugationClass.ADJ_I || cls == ConjugationClass.ADJ_II) adjectiveRows(word, cls) else verbRows(word, cls)

private fun verbRows(word: String, cls: ConjugationClass): List<ConjugationRow> {
    val f = when (cls) {
        ConjugationClass.ICHIDAN -> ichidanForms(word)
        ConjugationClass.KURU -> kuruForms(word)
        ConjugationClass.SURU -> suruForms(word)
        else -> godanForms(word, cls)
    }
    val stem = f.masuStem
    return listOf(
        ConjugationRow("Non-past", f.nonPast, polite(stem, "ます")),
        ConjugationRow("Negative", f.negative, polite(stem, "ません")),
        ConjugationRow("Past", f.past, polite(stem, "ました")),
        ConjugationRow("Past negative", f.pastNegative, polite(stem, "ませんでした")),
        ConjugationRow("て-form", f.te, null),
        ConjugationRow("Potential", f.potential, politeOfDerived(f.potential)),
        ConjugationRow("Passive", f.passive, politeOfDerived(f.passive)),
        ConjugationRow("Causative", f.causative, politeOfDerived(f.causative)),
        ConjugationRow("Volitional", f.volitional, polite(stem, "ましょう")),
        ConjugationRow("Imperative", f.imperative, null),
        ConjugationRow("Conditional ば", f.conditionalBa, null),
        ConjugationRow("Conditional たら", f.tara, polite(stem, "ましたら")),
    )
}

private fun adjectiveRows(word: String, cls: ConjugationClass): List<ConjugationRow> {
    // いい is the dictionary form of よい, which every other form is built on.
    val stem = if (cls == ConjugationClass.ADJ_II && word.endsWith("いい")) word.dropLast(2) + "よ" else word.dropLast(1)
    return listOf(
        ConjugationRow("Non-past", word, word + "です"),
        ConjugationRow("Negative", stem + "くない", stem + "くないです"),
        ConjugationRow("Past", stem + "かった", stem + "かったです"),
        ConjugationRow("Past negative", stem + "くなかった", stem + "くなかったです"),
        ConjugationRow("て-form", stem + "くて", null),
        ConjugationRow("Conditional ば", stem + "ければ", null),
        ConjugationRow("Conditional たら", stem + "かったら", null),
    )
}

/** The conjugation table of this result's word; empty when it is neither a verb nor an i-adjective. */
fun LookupResult.conjugations(): List<ConjugationRow> = conjugationClass()?.let { conjugate(entry.expression, it) }.orEmpty()

/** The class of this result's word, from the rules of its senses and their part-of-speech tags. */
fun LookupResult.conjugationClass(): ConjugationClass? {
    val tags = senses.flatMap { it.definitionTags } + glossarySenses(entry.glossaryJson).partsOfSpeech
    return conjugationClass(entry.expression, senses.flatMapTo(entry.rules.toMutableSet()) { it.rules }, tags)
}

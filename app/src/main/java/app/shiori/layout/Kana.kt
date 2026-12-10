package app.shiori.layout

/** Hiragana, katakana (including the long-vowel mark ー) or half-width katakana. */
fun isKanaChar(c: Char) = c in 'ぁ'..'ゟ' || c in '゠'..'ヿ' || c in 'ｦ'..'ﾟ'

/** A CJK ideograph (or the iteration mark 々), the characters that carry readings. */
fun isKanjiChar(c: Char) = c in '一'..'鿿' || c in '㐀'..'䶿' || c in '豈'..'﫿' || c == '々'

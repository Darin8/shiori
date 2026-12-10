package app.shiori.dict.ui

import app.shiori.anki.KnownWords
import app.shiori.audio.WordAudio
import app.shiori.dict.HitSummary
import app.shiori.dict.KanjiSection
import app.shiori.dict.LookupResult
import app.shiori.dict.SearchHit
import app.shiori.overlay.AddState
import kotlinx.coroutines.flow.StateFlow

/** What the Dictionary destination needs from the activity. The search functions block: they run on Dispatchers.IO. The Anki functions are main-safe. */
class DictionaryHost(
    val search: (query: String, englishReady: Boolean, cancelled: () -> Boolean) -> List<SearchHit>,
    val describe: (SearchHit) -> HitSummary,
    val entryResults: (expression: String, reading: String, inflection: List<String>) -> List<LookupResult>,
    /** The kanji of a headword with their readings and stroke order; blocks like the search functions. */
    val kanji: (expression: String) -> KanjiSection,
    val enabledCount: () -> Int,
    /** Progress of the English index: -1 not checked yet, 0..99 building, 100 ready. */
    val indexPercent: StateFlow<Int>,
    val startIndex: () -> Unit,
    val loadHistory: () -> List<String>,
    val saveHistory: (List<String>) -> Unit,
    val ankiState: suspend (LookupResult) -> Pair<AddState, String?>,
    val ankiAdd: suspend (LookupResult) -> Boolean,
    val audio: WordAudio,
    val known: KnownWords,
    val onAddDictionary: () -> Unit,
)

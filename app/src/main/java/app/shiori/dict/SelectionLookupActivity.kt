package app.shiori.dict

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import app.shiori.MainActivity
import app.shiori.anki.AnkiAddFlow
import app.shiori.container
import app.shiori.dict.ui.DictionaryHost
import app.shiori.dict.ui.SelectionLookup
import app.shiori.layout.Sentences
import app.shiori.settings.SettingsPage
import app.shiori.ui.SumiTheme

/**
 * Offered in the text-selection toolbar of other apps (PROCESS_TEXT): looks the selected text up in a card over that
 * app. It only reads the selection; it never returns text. A card's sentence is the one around the word.
 */
class SelectionLookupActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val text = selectionText(intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT))
        if (text.isEmpty()) {
            finish()
            return
        }
        val container = application.container
        val anki = AnkiAddFlow(container.exporter)
        val selection = SelectionSearch(
            wordSearch = { q, english, cancelled -> container.dictSearch.search(q, english, cancelled = cancelled) },
            leadingWordLength = { container.lookup.at(it, 0).firstOrNull()?.matched?.length ?: 0 },
        )
        val host = DictionaryHost(
            search = selection::search,
            describe = { container.dictSearch.describe(it) },
            entryResults = { e, r, steps -> container.dictSearch.entryResults(e, r, steps) },
            kanji = { container.kanjiLookup.section(it) },
            enabledCount = { container.dictionaryDb.enabledDictionaries().size },
            indexPercent = container.glossIndexer.percent,
            startIndex = { container.glossIndexer.start() },
            loadHistory = { emptyList() },
            saveHistory = {},
            ankiState = anki::state,
            ankiAdd = { r ->
                val at = text.indexOf(r.matched).coerceAtLeast(0)
                val range = Sentences.rangeAround(text, at)
                if (range.isEmpty()) anki.add(r, text, at, null)
                else anki.add(r, text.substring(range.first, range.last + 1), at - range.first, null)
            },
            audio = container.wordAudio,
            known = container.knownWords,
            onAddDictionary = ::openDictionarySettings,
        )
        setContent { SumiTheme { SelectionLookup(host, text, onDismiss = ::finish) } }
    }

    private fun openDictionarySettings() {
        startActivity(
            Intent(this, MainActivity::class.java)
                .putExtra(MainActivity.EXTRA_SETTINGS_PAGE, SettingsPage.Dictionaries.name)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        )
        finish()
    }
}

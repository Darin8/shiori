package app.shiori.grammar

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import app.shiori.MainActivity
import app.shiori.container
import app.shiori.grammar.ui.GrammarSheet
import app.shiori.settings.SettingsPage
import app.shiori.ui.SumiTheme

/** The grammar sheet over a screen that has no Compose of its own (the reader). */
class GrammarActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val sentence = intent.getStringExtra(EXTRA_SENTENCE).orEmpty()
        if (sentence.isBlank()) { finish(); return }
        val before = intent.getStringExtra(EXTRA_BEFORE)
        val grammar = application.container.grammar
        setContent {
            SumiTheme {
                GrammarSheet(
                    sentence, before, grammar::explain,
                    openSettings = {
                        startActivity(MainActivity.settingsIntent(this, SettingsPage.Translation))
                        finish()
                    },
                    onDismiss = ::finish,
                )
            }
        }
    }

    companion object {
        private const val EXTRA_SENTENCE = "sentence"
        private const val EXTRA_BEFORE = "before"

        fun open(context: Context, sentence: String, before: String?) = context.startActivity(
            Intent(context, GrammarActivity::class.java).putExtra(EXTRA_SENTENCE, sentence).putExtra(EXTRA_BEFORE, before),
        )
    }
}

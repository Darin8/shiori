package app.shiori

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.shiori.translate.TranslationSettings
import app.shiori.ui.SumiButton
import app.shiori.ui.SumiC
import app.shiori.ui.SumiSegmented
import app.shiori.ui.SumiStyle
import app.shiori.ui.SumiSwitch
import app.shiori.ui.SumiTextField
import kotlinx.coroutines.launch

internal val translationTargets = listOf("en", "zh", "ko", "es", "fr", "de")
private const val SAMPLE = "今日はいい天気ですね。"

internal fun languageName(code: String) = when (code) {
    "ja" -> "Japanese"
    "en" -> "English"
    "zh" -> "Chinese"
    "ko" -> "Korean"
    "es" -> "Spanish"
    "fr" -> "French"
    "de" -> "German"
    else -> code
}

/** "Japanese → English" for "ja-en". */
internal fun directionLabel(direction: String) =
    direction.split('-').let { (a, b) -> "${languageName(a)} → ${languageName(b)}" }

/**
 * Translation settings. In the reader, Translate in the sentence bar opens the phone's own translator and needs
 * nothing here. These settings are for translation inside Shiori (under a definition, and in games), which needs an
 * OpenAI-compatible server: llama-server, LM Studio or Ollama on a PC, or a hosted API.
 */
@Composable
fun TranslationDialog(
    initial: TranslationSettings,
    translate: suspend (String) -> String,
    onSave: (TranslationSettings) -> Unit,
    onDismiss: () -> Unit,
) {
    var url by rememberSaveable { mutableStateOf(initial.serverUrl) }
    var model by rememberSaveable { mutableStateOf(initial.serverModel) }
    var key by rememberSaveable { mutableStateOf(initial.serverApiKey) }
    var target by rememberSaveable { mutableStateOf(initial.targetLanguage) }
    var popup by rememberSaveable { mutableStateOf(initial.showInPopup) }
    var test by rememberSaveable { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    fun current() = initial.copy(
        serverUrl = url.trim(), serverModel = model.trim(), serverApiKey = key.trim(),
        targetLanguage = target, showInPopup = popup,
    )

    val serverSet = url.isNotBlank() && model.isNotBlank()

    Dialog(onDismissRequest = { onSave(current()); onDismiss() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier
                .padding(24.dp)
                .widthIn(max = 520.dp)
                .background(SumiC.panel, MaterialTheme.shapes.extraLarge)
                .border(1.dp, SumiC.outline, MaterialTheme.shapes.extraLarge)
                .verticalScroll(rememberScrollState())
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("Translate lines", style = SumiC.style(17.sp, weight = FontWeight.SemiBold))
            Text(
                "In the reader, Translate in the sentence bar opens the phone's translator (for example Samsung's). " +
                    "The server below is only needed for translations inside Shiori: under a definition, and in games.",
                style = SumiC.style(13.sp, SumiC.secondary),
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Show in popup", style = SumiC.style(14.sp), modifier = Modifier.weight(1f))
                SumiSwitch(popup, { popup = it; onSave(current()) })
            }
            Text("Translate into ${languageName(target)}", style = SumiC.style(14.sp))
            SumiSegmented(translationTargets.map { it.uppercase() }, translationTargets.indexOf(target).coerceAtLeast(0), itemWidth = 42.dp) {
                target = translationTargets[it]
                onSave(current())
            }

            test?.let { Text(it, style = SumiC.style(13.sp, SumiC.text), modifier = Modifier.fillMaxWidth()) }

            Text(
                "A translation model on a computer (llama-server, LM Studio or Ollama) or an online service. Enter it " +
                    "here and Shiori uses it for translations inside the app. Leave empty to turn those off.",
                style = SumiC.style(12.sp, SumiC.secondary),
                modifier = Modifier.padding(top = 4.dp),
            )
            SumiTextField(url, { url = it }, "Address", placeholder = "http://192.168.1.20:8080",
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
            SumiTextField(model, { model = it }, "Model name", placeholder = "qwen3-4b")
            SumiTextField(key, { key = it }, "API key (optional)", visualTransformation = PasswordVisualTransformation())

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                SumiButton("Test", enabled = serverSet) {
                    onSave(current())
                    test = "Translating “$SAMPLE”…"
                    scope.launch {
                        test = try { "$SAMPLE → ${translate(SAMPLE)}" } catch (e: Exception) { "Failed: ${e.message ?: "no response"}" }
                    }
                }
                Spacer(Modifier.weight(1f))
                SumiButton("Done", style = SumiStyle.FILLED) { onSave(current()); onDismiss() }
            }
        }
    }
}

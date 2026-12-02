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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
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
import app.shiori.ui.SumiTextField
import kotlinx.coroutines.launch

private val targets = listOf("en", "zh", "ko", "es", "fr", "de")
private const val SAMPLE = "今日はいい天気ですね。"

/**
 * Translation server setup. Any OpenAI-compatible endpoint works: llama.cpp's llama-server, LM Studio or Ollama on a
 * PC on the same network, or a hosted API. "Test" saves first, then translates a sample line through the real path.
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
    var test by rememberSaveable { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    fun current() = initial.copy(serverUrl = url.trim(), serverModel = model.trim(), serverApiKey = key.trim(), targetLanguage = target)

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier
                .padding(24.dp)
                .widthIn(max = 520.dp)
                .background(SumiC.panel, RoundedCornerShape(14.dp))
                .border(1.dp, SumiC.outline, RoundedCornerShape(14.dp))
                .verticalScroll(rememberScrollState())
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("Translate lines", style = SumiC.style(17.sp, weight = FontWeight.SemiBold))
            Text(
                "Shows a translation of the tapped line under the dictionary entry. Point Shiori at an OpenAI-compatible " +
                    "server, such as llama-server, LM Studio or Ollama on your PC. On-device models are planned.",
                style = SumiC.style(13.sp, SumiC.secondary),
            )
            SumiTextField(url, { url = it }, "Server URL", placeholder = "http://192.168.1.20:8080",
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
            SumiTextField(model, { model = it }, "Model", placeholder = "qwen3-4b")
            SumiTextField(key, { key = it }, "API key (optional)", visualTransformation = PasswordVisualTransformation())
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Text("Into", style = SumiC.style(14.sp), modifier = Modifier.padding(end = 10.dp))
                SumiSegmented(targets.map { it.uppercase() }, targets.indexOf(target).coerceAtLeast(0)) {
                    target = targets[it]
                }
            }
            test?.let { Text(it, style = SumiC.style(13.sp, SumiC.text), modifier = Modifier.fillMaxWidth()) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                SumiButton("Test", enabled = url.isNotBlank() && model.isNotBlank()) {
                    onSave(current())
                    test = "Translating “$SAMPLE”…"
                    scope.launch {
                        test = try { "$SAMPLE → ${translate(SAMPLE)}" } catch (e: Exception) { "Failed: ${e.message ?: "no response"}" }
                    }
                }
                Spacer(Modifier.weight(1f))
                SumiButton("Cancel", style = SumiStyle.GHOST, onClick = onDismiss)
                SumiButton("Save", style = SumiStyle.FILLED) { onSave(current()); onDismiss() }
            }
        }
    }
}

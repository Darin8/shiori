package app.shiori.translate.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.clickable
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import app.shiori.translate.TranslationSettings
import app.shiori.ui.SwitchListItem
import app.shiori.ui.focusRing
import app.shiori.ui.screenMargin
import kotlinx.coroutines.delay
import kotlinx.coroutines.CancellationException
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
 * Settings > Translation. In the reader, Translate in the sentence bar opens the phone's own translator and needs
 * nothing here. These settings are for translation inside Shiori (under a definition, and in games), which needs an
 * OpenAI-compatible server: llama-server, LM Studio or Ollama on a PC, or a hosted API.
 *
 * Changes are saved as they are made (text fields a moment after typing) and once more when the page is left.
 */
@Composable
fun TranslationPage(
    initial: TranslationSettings,
    translate: suspend (String) -> String,
    onSave: (TranslationSettings) -> Unit,
    modifier: Modifier = Modifier,
) {
    var url by rememberSaveable { mutableStateOf(initial.serverUrl) }
    var model by rememberSaveable { mutableStateOf(initial.serverModel) }
    var key by rememberSaveable { mutableStateOf(initial.serverApiKey) }
    var target by rememberSaveable { mutableStateOf(initial.targetLanguage) }
    var popup by rememberSaveable { mutableStateOf(initial.showInPopup) }
    var test by rememberSaveable { mutableStateOf<String?>(null) }
    var languageMenu by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun current() = initial.copy(
        serverUrl = url.trim(), serverModel = model.trim(), serverApiKey = key.trim(),
        targetLanguage = target, showInPopup = popup,
    )

    val latest by rememberUpdatedState(::current)
    val save by rememberUpdatedState(onSave)
    // Typing saves after a pause; leaving the page saves whatever is there.
    LaunchedEffect(url, model, key) { delay(500); save(latest()) }
    DisposableEffect(Unit) { onDispose { save(latest()) } }

    val serverSet = url.isNotBlank() && model.isNotBlank()
    val margin = screenMargin()

    Column(
        modifier
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = margin, vertical = 8.dp)
            .widthIn(max = 560.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            "In the reader, Translate in the sentence bar opens the phone's translator (for example Samsung's). " +
                "The server below is only needed for translations inside Shiori: under a definition, and in games.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        SwitchListItem(
            "Show translation in the popup", popup, { popup = it; save(latest()) },
            Modifier.fillMaxWidth(),
        )
        Box {
            ListItem(
                headlineContent = { Text("Translate into") },
                trailingContent = { Text(languageName(target), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary) },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                modifier = Modifier
                    .focusRing(MaterialTheme.shapes.medium)
                    .clickable { languageMenu = true },
            )
            DropdownMenu(expanded = languageMenu, onDismissRequest = { languageMenu = false }) {
                translationTargets.forEach { code ->
                    DropdownMenuItem(
                        text = { Text(languageName(code)) },
                        onClick = { target = code; languageMenu = false; save(latest()) },
                        modifier = Modifier.focusRing(MaterialTheme.shapes.extraSmall),
                    )
                }
            }
        }
        Text(
            "A translation model on a computer (llama-server, LM Studio or Ollama) or an online service. Enter it " +
                "here and Shiori uses it for translations inside the app. Leave empty to turn those off.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 8.dp, start = 16.dp, end = 16.dp),
        )
        Field(url, { url = it }, "Address", "http://192.168.1.20:8080", KeyboardOptions(keyboardType = KeyboardType.Uri))
        Field(model, { model = it }, "Model name", "qwen3-4b")
        Field(key, { key = it }, "API key (optional)", null, password = true)
        OutlinedButton(
            onClick = {
                save(current())
                test = "Translating “$SAMPLE”…"
                scope.launch {
                    test = try {
                        "$SAMPLE → ${translate(SAMPLE)}"
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        "Failed: ${e.message ?: "no response"}"
                    }
                }
            },
            enabled = serverSet,
            modifier = Modifier.padding(top = 8.dp).focusRing(CircleShape),
        ) { Text("Test") }
        test?.let { Text(it, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.fillMaxWidth()) }
    }
}

@Composable
private fun Field(
    value: String,
    onChange: (String) -> Unit,
    label: String,
    placeholder: String?,
    keyboard: KeyboardOptions = KeyboardOptions.Default,
    password: Boolean = false,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
        label = { Text(label) },
        placeholder = placeholder?.let { { Text(it) } },
        visualTransformation = if (password) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
        keyboardOptions = keyboard,
    )
}

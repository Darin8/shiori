package app.shiori

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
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
import app.shiori.translate.OfflineModels
import app.shiori.translate.OfflineModels.State
import app.shiori.translate.mnn.GemmaE2BEngine
import app.shiori.translate.mnn.HyMt2Engine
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

/** What the dialog needs to know about the offline models, as plain data so previews and tests can fake it. */
data class OfflineModelsUi(
    /** Directions needed for the chosen target, in order (ja-en, then en-xx when pivoting). */
    val needed: List<String>,
    /** Other directions on the phone, which the user may want to delete. */
    val otherInstalled: List<String>,
    val states: Map<String, State>,
    val sizes: Map<String, Long>,
    /** False when this device can't run the on-phone engine (not an ARM device). */
    val supported: Boolean = true,
    /** State of the optional Hy-MT2 language model. */
    val llmState: State = State.NotInstalled,
    val llmSize: Long = 0,
    /** False when this device can't run Hy-MT2 (not ARM, or too little RAM). */
    val llmSupported: Boolean = true,
    /** Total RAM in bytes, shown when the device is too small for Hy-MT2 or Gemma. */
    val totalRam: Long = 0,
    /** State of the optional Gemma 4 E2B language model. */
    val gemmaState: State = State.NotInstalled,
    val gemmaSize: Long = 0,
    /** False when this device can't run Gemma 4 E2B (not ARM, or too little RAM). */
    val gemmaSupported: Boolean = true,
)

/**
 * Translation settings. Translation runs on the phone with Firefox Translations once its model is downloaded; that is
 * the normal path. A server (llama-server, LM Studio or Ollama on a PC, or a hosted API) is an optional extra, kept
 * under Advanced.
 */
@Composable
fun TranslationDialog(
    initial: TranslationSettings,
    models: (target: String) -> OfflineModelsUi,
    onDownload: (String) -> Unit,
    onCancel: (String) -> Unit,
    onDelete: (String) -> Unit,
    translate: suspend (String) -> String,
    onSave: (TranslationSettings) -> Unit,
    onDismiss: () -> Unit,
) {
    var url by rememberSaveable { mutableStateOf(initial.serverUrl) }
    var model by rememberSaveable { mutableStateOf(initial.serverModel) }
    var key by rememberSaveable { mutableStateOf(initial.serverApiKey) }
    var target by rememberSaveable { mutableStateOf(initial.targetLanguage) }
    var popup by rememberSaveable { mutableStateOf(initial.showInPopup) }
    var advanced by rememberSaveable { mutableStateOf(false) }
    var test by rememberSaveable { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    fun current() = initial.copy(
        serverUrl = url.trim(), serverModel = model.trim(), serverApiKey = key.trim(),
        targetLanguage = target, showInPopup = popup,
    )

    val m = models(target)
    val ready = (m.supported && m.needed.isNotEmpty() && m.needed.all { m.states[it] == State.Installed }) ||
        (m.llmSupported && m.llmState == State.Installed) || (m.gemmaSupported && m.gemmaState == State.Installed)
    val serverSet = url.isNotBlank() && model.isNotBlank()

    Dialog(onDismissRequest = { onSave(current()); onDismiss() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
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
                "Shows a translation under the dictionary entry when you tap a word. It runs on this phone: download " +
                    "the model once and it works offline. Nothing is sent anywhere.",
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

            Text("On this phone", style = SumiC.style(14.sp, weight = FontWeight.SemiBold), modifier = Modifier.padding(top = 6.dp))
            if (!m.supported) {
                Text(
                    "This device can't run the on-phone model: it needs an ARM processor, like most Android phones " +
                        "and handhelds. You can still use a computer under Advanced.",
                    style = SumiC.style(12.sp, SumiC.accent),
                )
            } else if (m.needed.size > 1) {
                Text(
                    "${languageName(target)} goes through English, so it needs both models.",
                    style = SumiC.style(12.sp, SumiC.meta),
                )
            }
            // Where the engine can't run, still list what is on disk so it can be deleted.
            m.needed.filter { m.supported || m.states[it] == State.Installed }.forEach { d -> ModelRow(d, m.states[d] ?: State.NotInstalled, m.sizes[d] ?: 0, onDownload, onCancel, onDelete) }
            if (m.otherInstalled.isNotEmpty()) {
                Text("Other downloaded models", style = SumiC.style(12.sp, SumiC.meta), modifier = Modifier.padding(top = 4.dp))
                m.otherInstalled.forEach { d -> ModelRow(d, m.states[d] ?: State.Installed, m.sizes[d] ?: 0, onDownload, onCancel, onDelete) }
            }
            Text(
                "Firefox Translations models by Mozilla, downloaded from Mozilla's servers.",
                style = SumiC.style(11.sp, SumiC.faint),
            )

            // Gemma 4 E2B and Hy-MT2: optional bigger models. Where the device can't run one, still list it if it is on disk.
            Text("Higher quality (optional)", style = SumiC.style(14.sp, weight = FontWeight.SemiBold), modifier = Modifier.padding(top = 6.dp))
            if (m.gemmaSupported || m.gemmaState == State.Installed) {
                ModelRow(
                    GemmaE2BEngine.KEY, m.gemmaState, m.gemmaSize, onDownload, onCancel, onDelete,
                    title = "Gemma 4 E2B (Google)",
                    notInstalled = "${OfflineModels.size(m.gemmaSize)} · most accurate, slowest",
                    canDownload = m.gemmaSupported,
                )
            }
            if (m.gemmaSupported) {
                Text(
                    "The most accurate, and the slowest. Used first once downloaded, and when you read a book it " +
                        "also uses the text before the sentence. Needs 6 GB of RAM.",
                    style = SumiC.style(12.sp, SumiC.meta),
                )
            } else {
                Text(
                    "This device can't run it: it needs an ARM processor and 6 GB of RAM (this one has " +
                        "${"%.1f".format(java.util.Locale.US, m.totalRam / 1_000_000_000.0)} GB).",
                    style = SumiC.style(12.sp, SumiC.accent),
                )
            }
            Text(
                "Gemma 4 E2B by Google (Apache-2.0), MNN conversion by the MNN team, downloaded from Hugging Face.",
                style = SumiC.style(11.sp, SumiC.faint),
            )
            if (m.llmSupported || m.llmState == State.Installed) {
                ModelRow(
                    HyMt2Engine.KEY, m.llmState, m.llmSize, onDownload, onCancel, onDelete,
                    title = "Hy-MT2 1.8B (Tencent)",
                    notInstalled = "${OfflineModels.size(m.llmSize)} · more natural, slower",
                    canDownload = m.llmSupported,
                )
            }
            if (m.llmSupported) {
                Text(
                    "Used instead of Firefox Translations once downloaded. Needs 5 GB of RAM.",
                    style = SumiC.style(12.sp, SumiC.meta),
                )
            } else {
                Text(
                    "This device can't run it: it needs an ARM processor and 5 GB of RAM (this one has " +
                        "${"%.1f".format(java.util.Locale.US, m.totalRam / 1_000_000_000.0)} GB).",
                    style = SumiC.style(12.sp, SumiC.accent),
                )
            }
            Text(
                "Hy-MT2 by Tencent (Apache-2.0), MNN conversion by starsharp06sharp, downloaded from Hugging Face.",
                style = SumiC.style(11.sp, SumiC.faint),
            )

            test?.let { Text(it, style = SumiC.style(13.sp, SumiC.text), modifier = Modifier.fillMaxWidth()) }

            // Advanced: an optional server. Collapsed by default, and never needed.
            Row(
                Modifier.fillMaxWidth().padding(top = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SumiButton(if (advanced) "▾ Advanced" else "▸ Advanced", style = SumiStyle.GHOST, padding = 0.dp) { advanced = !advanced }
            }
            if (advanced) {
                Text(
                    "Optional. If you run a translation model on a computer (llama-server, LM Studio or Ollama) or use an " +
                        "online service, enter it here and Shiori will use it when the phone's model can't translate. " +
                        "Leave empty to translate only on the phone.",
                    style = SumiC.style(12.sp, SumiC.secondary),
                )
                SumiTextField(url, { url = it }, "Address", placeholder = "http://192.168.1.20:8080",
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
                SumiTextField(model, { model = it }, "Model name", placeholder = "qwen3-4b")
                SumiTextField(key, { key = it }, "API key (optional)", visualTransformation = PasswordVisualTransformation())
            }

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                SumiButton("Test", enabled = ready || serverSet) {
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

@Composable
private fun ModelRow(
    direction: String,
    state: State,
    size: Long,
    onDownload: (String) -> Unit,
    onCancel: (String) -> Unit,
    onDelete: (String) -> Unit,
    /** Shown instead of the "Japanese → English" label, for models that aren't a translation direction. */
    title: String = directionLabel(direction),
    /** Subtitle before download; defaults to the size. */
    notInstalled: String = OfflineModels.size(size),
    canDownload: Boolean = true,
) {
    Row(
        Modifier.fillMaxWidth().background(SumiC.row, RoundedCornerShape(9.dp)).padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = SumiC.style(14.sp))
            val sub = when (state) {
                State.NotInstalled -> notInstalled
                State.Installed -> "Downloaded · ${OfflineModels.size(size)}"
                is State.Downloading -> "Downloading · ${(state.fraction * 100).toInt()}% of ${OfflineModels.size(size)}"
                is State.Failed -> state.message
            }
            Text(sub, style = SumiC.style(12.sp, if (state is State.Failed) SumiC.accent else SumiC.meta))
            if (state is State.Downloading) {
                Box(Modifier.padding(top = 4.dp).fillMaxWidth().height(3.dp).background(SumiC.control, RoundedCornerShape(2.dp))) {
                    Box(Modifier.fillMaxWidth(state.fraction).fillMaxHeight().background(SumiC.accent, RoundedCornerShape(2.dp)))
                }
            }
        }
        Spacer(Modifier.width(10.dp))
        when (state) {
            State.NotInstalled -> if (canDownload) SumiButton("Download") { onDownload(direction) }
            is State.Failed -> if (canDownload) SumiButton("Retry") { onDownload(direction) }
            is State.Downloading -> SumiButton("Cancel", style = SumiStyle.GHOST) { onCancel(direction) }
            State.Installed -> SumiButton("Delete", style = SumiStyle.GHOST) { onDelete(direction) }
        }
    }
}

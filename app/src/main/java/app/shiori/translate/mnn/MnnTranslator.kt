// Adapted from PlayTranslate (github.com/dominostars/playtranslate, commit 8129740, GPL-3.0):
// translation/mnn/MnnTranslator.kt (translation path; the prompt comes from the caller, so no prompt-style switch).
package app.shiori.translate.mnn

import android.app.ActivityManager
import android.content.Context
import android.os.StatFs
import android.util.Log
import com.playtranslate.mnn.InferenceEngine
import com.playtranslate.mnn.MMAP_CACHE_DIR_NAME
import com.playtranslate.mnn.MmapWeightCache
import com.playtranslate.mnn.MnnChat
import com.playtranslate.mnn.isModelLoaded
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File

/** A prompt in a model's own chat envelope: the cached part, the per-call part, and the marker generation ends at. */
class MnnPrompt(val system: String, val user: String, val eos: String)

/**
 * Process-wide wrapper around the MNN LLM engine: one engine, one lock, one cached instruction block. It knows no
 * model: [HyMt2Engine] and [GemmaE2BEngine] each build their [MnnPrompt] with their own template.
 *
 * The native side holds shared state (the loaded model, the KV position after the instruction), so every call goes
 * through [mutex]. The instruction (the prompt's system part) is decoded once and kept in the KV cache while it stays
 * the same; later lines rewind to just after it and decode only themselves. Loading a different model unloads the
 * current one first.
 *
 * Memory: if free RAM is below the model's floor at load time, weights load as file-backed mmap pages (slower, but
 * the system can page them out instead of killing the app). That needs a cache on disk the size of the weights; when
 * neither fits, the call fails and the next engine in the list (Firefox Translations) takes over.
 */
class MnnTranslator private constructor(private val context: Context) {
    private val engine: InferenceEngine by lazy { MnnChat.getInferenceEngine(context) }
    private val mutex = Mutex()

    @Volatile private var loadedModelPath: String? = null
    private var lastSystemBlock: String? = null

    /**
     * Runs [prompt] on the model at [modelPath] and returns the output, cut at the prompt's end marker and trimmed.
     * [modelName] and the two lengths only feed the timing log line. Switching to a different [modelPath] unloads the
     * loaded model first (see [ensureLoaded]); switching the system part re-decodes it.
     */
    suspend fun translate(
        modelName: String,
        prompt: MnnPrompt,
        modelPath: String,
        availMemFloorBytes: Long,
        textChars: Int,
        contextChars: Int = 0,
    ): String {
        val run = run(prompt, modelPath, availMemFloorBytes)
        Log.i(TAG, "translate[$modelName]: reload=${run.reloaded} ${run.ms} ms, $textChars chars, ctx=$contextChars")
        return run.output
    }

    /**
     * Runs a raw prompt: [system] is the cached part (decoded once while it stays the same), [user] the per-call part,
     * [eos] the marker the output is cut at (Hy-MT2's by default), [maxNewTokens] the generation limit. Returns the output and the generation time in ms.
     * For benchmarks.
     */
    internal suspend fun generate(
        system: String,
        user: String,
        modelPath: String,
        availMemFloorBytes: Long,
        eos: String = HyMtChatTemplate.EOS,
        maxNewTokens: Int = MAX_NEW_TOKENS,
    ): Pair<String, Long> {
        val run = run(MnnPrompt(system, user, eos), modelPath, availMemFloorBytes, maxNewTokens)
        return run.output to run.ms
    }

    private class Run(val output: String, val ms: Long, val reloaded: Boolean)

    private suspend fun run(prompt: MnnPrompt, modelPath: String, availMemFloorBytes: Long, maxNewTokens: Int = MAX_NEW_TOKENS): Run = mutex.withLock {
        val system = prompt.system
        val user = prompt.user
        val didReload = ensureLoaded(modelPath, availMemFloorBytes)
        if (didReload || lastSystemBlock != system) {
            engine.setSystemPrompt(system)
            lastSystemBlock = system
        } else {
            engine.resetForNextPrompt()
        }
        val sb = StringBuilder()
        val start = System.nanoTime()
        engine.sendUserPrompt(user, predictLength = maxNewTokens).collect { sb.append(it) }
        val ms = (System.nanoTime() - start) / 1_000_000
        Run(sb.toString().substringBefore(prompt.eos).trim(), ms, didReload)
    }

    /**
     * Unloads the model at [modelPath] if it is the loaded one. Call before deleting its files: an mmap'd weight
     * cache frees no disk until it is unmapped.
     */
    suspend fun unloadIfLoaded(modelPath: String) = mutex.withLock {
        if (loadedModelPath != modelPath) return@withLock
        val state = engine.state.value
        if (state.isModelLoaded || state is InferenceEngine.State.Error) {
            runCatching { engine.cleanUp() }.onFailure { Log.w(TAG, "unload: $it (ignored)") }
        }
        loadedModelPath = null
        lastSystemBlock = null
    }

    /** True if this call (re)loaded the model. */
    private suspend fun ensureLoaded(modelPath: String, availMemFloorBytes: Long): Boolean {
        if (loadedModelPath == modelPath && engine.state.value.isModelLoaded) return false

        if (engine.state.value.isModelLoaded && loadedModelPath != modelPath) {
            runCatching { engine.cleanUp() }.onFailure { Log.w(TAG, "swap cleanup: $it (ignored)") }
            loadedModelPath = null
            lastSystemBlock = null
        }

        val useMmap = lowOnMemory(availMemFloorBytes)
        if (useMmap && !MmapWeightCache.dropStaleLayout(File(modelPath))) {
            throw IllegalStateException("Low on memory and a stale weight cache could not be removed")
        }
        if (useMmap && !mmapCacheCanFit(modelPath)) {
            throw IllegalStateException("Low on memory and not enough storage for the weight cache")
        }

        if (engine.state.value is InferenceEngine.State.Error) {
            runCatching { engine.cleanUp() }.onFailure { Log.w(TAG, "error recovery: $it (ignored)") }
            loadedModelPath = null
            lastSystemBlock = null
        }
        if (engine.state.value !is InferenceEngine.State.Initialized) {
            engine.state.firstOrNull { it is InferenceEngine.State.Initialized || it is InferenceEngine.State.Error }
            val s = engine.state.value
            if (s is InferenceEngine.State.Error) throw IllegalStateException("MNN engine failed to start: ${s.exception.message}", s.exception)
        }
        engine.loadModel(modelPath, useMmap)
        loadedModelPath = modelPath
        lastSystemBlock = null
        return true
    }

    private fun lowOnMemory(floor: Long): Boolean {
        val mi = ActivityManager.MemoryInfo()
        (context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(mi)
        return mi.availMem < floor
    }

    /** The mmap cache is already written, or there is room for it (the weights' size plus 100 MB). */
    private fun mmapCacheCanFit(modelPath: String): Boolean {
        val cacheDir = File(modelPath, MMAP_CACHE_DIR_NAME)
        if (cacheDir.listFiles()?.any { it.name.endsWith("sync.static") } == true) return true
        val weights = File(modelPath).listFiles()
            ?.filter { it.isFile && (it.name.endsWith(".weight") || it.name.endsWith(".bin")) }
            ?.sumOf { it.length() } ?: 0L
        if (weights <= 0L) return false
        val free = runCatching { StatFs(modelPath).availableBytes }.getOrElse { return false }
        if (free < weights + 100L * 1024 * 1024) return false
        return cacheDir.exists() || cacheDir.mkdirs()
    }

    companion object {
        private const val TAG = "MnnTranslator"

        /** A line or a few; a runaway generation stops here. */
        private const val MAX_NEW_TOKENS = 256

        @Volatile private var INSTANCE: MnnTranslator? = null

        fun getInstance(context: Context): MnnTranslator =
            INSTANCE ?: synchronized(this) {
                INSTANCE ?: MnnTranslator(context.applicationContext).also { INSTANCE = it }
            }
    }
}

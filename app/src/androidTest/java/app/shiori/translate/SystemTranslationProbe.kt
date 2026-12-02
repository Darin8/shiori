package app.shiori.translate

import android.icu.util.ULocale
import android.os.Build
import android.os.CancellationSignal
import android.util.Log
import android.view.translation.TranslationCapability
import android.view.translation.TranslationContext
import android.view.translation.TranslationManager
import android.view.translation.TranslationRequest
import android.view.translation.TranslationRequestValue
import android.view.translation.TranslationResponse
import android.view.translation.TranslationResponseValue
import android.view.translation.TranslationSpec
import android.view.translation.Translator
import androidx.annotation.RequiresApi
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Probe, not a test: can a third-party app use the system (Samsung) on-device translation through the public
 * `android.view.translation.TranslationManager`? Logs to logcat tag `SysTrBench` and writes `files/systr-probe.txt`.
 * Never fails on "unsupported"; every exception is logged. Run WITHOUT uninstalling the app:
 * ```
 * adb shell am instrument -w -e class app.shiori.translate.SystemTranslationProbe app.retromine.test/androidx.test.runner.AndroidJUnitRunner
 * adb logcat -s SysTrBench          # or: adb shell run-as app.retromine cat files/systr-probe.txt
 * ```
 */
@RunWith(AndroidJUnit4::class)
class SystemTranslationProbe {
    private val report = StringBuilder()
    private val executor = Executors.newSingleThreadExecutor()

    private fun log(s: String) {
        Log.i(TAG, s)
        report.append(s).append('\n')
    }

    private fun err(what: String, t: Throwable) = log("$what threw ${t.javaClass.name}: ${t.message}")

    private val sentences = listOf(
        "つまり、棚の中身まで覚えてない。",
        "でもキミの脳は、いつもどおりと思っちゃってるわけだよね。",
        "動物って、異常なしと感じると注意力を落としちゃうものなんだ』",
        "『それは……たしかに』",
        "先輩の言葉を聞いて俺は唸ってしまった。",
        "目の前で自分を使って証明させられたばかりだったので説得力もひとしおだ。",
    )

    @Test
    fun probe() {
        assumeTrue(Build.VERSION.SDK_INT >= 31)
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        try {
            run(ctx)
        } catch (t: Throwable) {
            err("probe", t)
        } finally {
            executor.shutdownNow()
            try {
                File(ctx.filesDir, "systr-probe.txt").writeText(report.toString(), Charsets.UTF_8)
            } catch (t: Throwable) {
                Log.i(TAG, "report write failed: $t")
            }
        }
    }

    @RequiresApi(31)
    private fun run(ctx: android.content.Context) {
        log("manufacturer=${Build.MANUFACTURER} model=${Build.MODEL} sdk=${Build.VERSION.SDK_INT}")
        val tm = ctx.getSystemService(TranslationManager::class.java)
        log("TranslationManager null=${tm == null}")
        if (tm == null) return

        try {
            log("settingsActivityIntent=${tm.onDeviceTranslationSettingsActivityIntent}")
        } catch (t: Throwable) {
            err("getOnDeviceTranslationSettingsActivityIntent", t)
        }

        val listener = java.util.function.Consumer<TranslationCapability> { c ->
            log("CAPABILITY UPDATE: ${c.sourceSpec.locale.toLanguageTag()} -> ${c.targetSpec.locale.toLanguageTag()} state=${stateName(c.state)}(${c.state})")
        }
        try {
            tm.addOnDeviceTranslationCapabilityUpdateListener(executor, listener)
            log("capability update listener added")
        } catch (t: Throwable) {
            err("addOnDeviceTranslationCapabilityUpdateListener", t)
        }
        try {
            runPairs(tm)
        } finally {
            try {
                tm.removeOnDeviceTranslationCapabilityUpdateListener(listener)
            } catch (t: Throwable) {
                err("removeOnDeviceTranslationCapabilityUpdateListener", t)
            }
        }
    }

    @RequiresApi(31)
    private fun runPairs(tm: TranslationManager) {
        for ((src, dst) in listOf("ja" to "en", "en" to "ja")) {
            log("===== $src -> $dst =====")
            capabilities(tm)
            val translator = createTranslator(tm, src, dst)
            log("translator for $src->$dst: ${if (translator == null) "NULL (unsupported/refused)" else "created"}")
            if (translator != null) {
                if (src == "ja") translateAll(translator, "ja/en", sentences)
                try {
                    translator.destroy()
                } catch (t: Throwable) {
                    err("destroy", t)
                }
            }
        }
        runRegional(tm)
    }

    @RequiresApi(31)
    private fun runRegional(tm: TranslationManager) {
        log("===== second translator ja_JP -> en_US =====")
        val translator = createTranslator(tm, "ja_JP", "en_US")
        log("translator ja_JP->en_US: ${if (translator == null) "NULL" else "created"}")
        if (translator != null) {
            translateAll(translator, "ja_JP/en_US", sentences.take(2), batch = false)
            try { translator.destroy() } catch (t: Throwable) { err("destroy", t) }
        }
    }

    @RequiresApi(31)
    private fun capabilities(tm: TranslationManager) {
        val ref = AtomicReference<Result<Set<TranslationCapability>>>()
        val latch = CountDownLatch(1)
        Thread {
            ref.set(runCatching { tm.getOnDeviceTranslationCapabilities(TranslationSpec.DATA_FORMAT_TEXT, TranslationSpec.DATA_FORMAT_TEXT) })
            latch.countDown()
        }.start()
        if (!latch.await(30, TimeUnit.SECONDS)) {
            log("capabilities: timed out after 30 s")
            return
        }
        val r = ref.get()
        r.onFailure { err("getOnDeviceTranslationCapabilities", it) }
        val caps = r.getOrNull() ?: return
        log("capabilities count=${caps.size}")
        for (c in caps) {
            try {
                log(
                    "  ${c.sourceSpec.locale.toLanguageTag()} -> ${c.targetSpec.locale.toLanguageTag()} state=${stateName(c.state)}(${c.state}) " +
                        "uiTranslationEnabled=${c.isUiTranslationEnabled} flags=${c.supportedTranslationFlags}"
                )
            } catch (t: Throwable) {
                err("capability dump", t)
            }
        }
    }

    private fun stateName(s: Int) = when (s) {
        TranslationCapability.STATE_AVAILABLE_TO_DOWNLOAD -> "STATE_AVAILABLE_TO_DOWNLOAD"
        TranslationCapability.STATE_DOWNLOADING -> "STATE_DOWNLOADING"
        TranslationCapability.STATE_ON_DEVICE -> "STATE_ON_DEVICE"
        TranslationCapability.STATE_NOT_AVAILABLE -> "STATE_NOT_AVAILABLE"
        5 -> "STATE_REMOVED_AND_AVAILABLE"
        else -> "UNKNOWN"
    }

    @RequiresApi(31)
    private fun createTranslator(tm: TranslationManager, src: String, dst: String): Translator? {
        return try {
            val tctx = TranslationContext.Builder(
                TranslationSpec(ULocale(src), TranslationSpec.DATA_FORMAT_TEXT),
                TranslationSpec(ULocale(dst), TranslationSpec.DATA_FORMAT_TEXT),
            ).build()
            val ref = AtomicReference<Translator?>()
            val latch = CountDownLatch(1)
            val t0 = System.currentTimeMillis()
            tm.createOnDeviceTranslator(tctx, executor) { t ->
                ref.set(t)
                latch.countDown()
            }
            val ok = latch.await(20, TimeUnit.SECONDS)
            log("createOnDeviceTranslator $src->$dst callback=$ok in ${System.currentTimeMillis() - t0} ms")
            ref.get()
        } catch (t: Throwable) {
            err("createOnDeviceTranslator $src->$dst", t)
            null
        }
    }

    @RequiresApi(31)
    private fun translateAll(tr: Translator, label: String, list: List<String>, batch: Boolean = true) {
        log("[$label] waiting 3 s for the engine to bind")
        Thread.sleep(3000)
        for (s in list) {
            for (attempt in 1..5) {
                val ok = request(tr, "$label single attempt $attempt", listOf(s))
                if (ok) break
                if (attempt < 5) Thread.sleep(2000)
            }
        }
        if (batch) request(tr, "$label batch", list)
    }

    @RequiresApi(31)
    private fun request(tr: Translator, label: String, texts: List<String>): Boolean {
        try {
            val req = TranslationRequest.Builder()
                .setTranslationRequestValues(texts.map { TranslationRequestValue.forText(it) })
                .build()
            val ref = AtomicReference<TranslationResponse?>()
            val latch = CountDownLatch(1)
            val t0 = System.currentTimeMillis()
            tr.translate(req, CancellationSignal(), executor) { resp ->
                ref.set(resp)
                latch.countDown()
            }
            val ok = latch.await(30, TimeUnit.SECONDS)
            val ms = System.currentTimeMillis() - t0
            val resp = ref.get()
            if (!ok || resp == null) {
                log("[$label] ${texts.first().take(20)} : no response (timedOut=${!ok}) after $ms ms")
                return false
            }
            log("[$label] in=${if (texts.size == 1) texts[0] else "${texts.size} sentences"} ms=$ms status=${statusName(resp.translationStatus)} final=${resp.isFinalResponse}")
            val vals = resp.translationResponseValues
            if (vals == null) {
                log("  (no response values)")
                return resp.translationStatus == TranslationResponse.TRANSLATION_STATUS_SUCCESS
            }
            for (i in 0 until vals.size()) {
                val v: TranslationResponseValue = vals.valueAt(i)
                val translit = v.transliteration
                val st = if (v.statusCode == TranslationResponseValue.STATUS_SUCCESS) "STATUS_SUCCESS" else "STATUS_ERROR(${v.statusCode})"
                log("  #${vals.keyAt(i)} status=$st text=${v.text}" + (if (translit != null) " transliteration=$translit" else ""))
            }
            return resp.translationStatus == TranslationResponse.TRANSLATION_STATUS_SUCCESS
        } catch (t: Throwable) {
            err("translate[$label]", t)
            return false
        }
        return false
    }

    private fun statusName(s: Int) = when (s) {
        TranslationResponse.TRANSLATION_STATUS_SUCCESS -> "TRANSLATION_STATUS_SUCCESS"
        TranslationResponse.TRANSLATION_STATUS_UNKNOWN_ERROR -> "TRANSLATION_STATUS_UNKNOWN_ERROR"
        TranslationResponse.TRANSLATION_STATUS_CONTEXT_UNSUPPORTED -> "TRANSLATION_STATUS_CONTEXT_UNSUPPORTED"
        else -> "UNKNOWN($s)"
    }

    private companion object {
        const val TAG = "SysTrBench"
    }
}

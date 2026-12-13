package app.shiori.session

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.util.Log
import app.shiori.LOG_TAG
import app.shiori.MainActivity
import app.shiori.anki.AnkiAddFlow
import app.shiori.dict.Lookup
import app.shiori.translate.TranslationController
import app.shiori.translate.lineTranslation
import app.shiori.audio.WordAudio
import app.shiori.dict.LookupResult
import app.shiori.layout.TextBlocks
import app.shiori.ocr.OcrLine
import app.shiori.overlay.AddState
import app.shiori.anki.KnownWords
import app.shiori.overlay.EntryPopup
import app.shiori.overlay.FuriganaReadings
import app.shiori.overlay.HeldReadings
import app.shiori.overlay.carryReadings
import app.shiori.overlay.RubyMark
import app.shiori.overlay.Hit
import app.shiori.overlay.LineTranslation
import app.shiori.overlay.TapLayerOverlay
import android.database.sqlite.SQLiteException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import java.io.File

/** Real [TapUi]: tap layer over the game, tap to look up, popup, add to Anki. View work runs on the main thread. */
class OverlayTapUi(
    private val context: Context,
    private val lookup: Lookup,
    private val translation: TranslationController,
    private val anki: AnkiAddFlow,
    private val audio: WordAudio,
    private val known: KnownWords,
    private val scope: CoroutineScope,
    private val readings: FuriganaReadings,
    private val furiganaEnabled: () -> Boolean,
    /** The game's latest voice line as an audio file, or null when none is recorded. */
    private val voiceLine: suspend () -> File? = { null },
) : TapUi {
    private val main = Handler(Looper.getMainLooper())
    private val overlay = TapLayerOverlay(context)
    private var frame: Bitmap? = null
    private var popup: EntryPopup? = null
    private var tapSeq = 0
    private var shownLines: List<OcrLine> = emptyList()
    private var furiganaSeq = 0
    private var furiganaJob: Job? = null
    @Volatile private var popupShown = false

    override val popupOpen: Boolean get() = popupShown

    /** Main thread only: the readings drawn per line, kept while their line stays on screen. */
    private var held: List<HeldReadings> = emptyList()
    @Volatile private var readingsShown: List<RubyMark> = emptyList()
    override val drawnReadings: List<RubyMark> get() = readingsShown

    private fun showReadings(marks: List<RubyMark>) {
        readingsShown = marks
        overlay.setFurigana(marks)
    }

    /** Main thread only: a popup is on screen. */
    private fun setPopup(p: EntryPopup?) {
        popup = p
        popupShown = p != null
    }

    fun popupKey(keyCode: Int): Boolean = popup?.onKey(keyCode) ?: false

    /** The newest result that arrived under an open popup, shown once it closes so the layer never keeps older lines. */
    private var deferred: Deferred? = null

    private class Deferred(val frame: Bitmap, val lines: List<OcrLine>, val canShow: () -> Boolean)

    override fun update(frame: Bitmap, lines: List<OcrLine>, canShow: () -> Boolean) {
        main.post {
            if (popup != null) { deferred = Deferred(frame, lines, canShow); return@post }
            // Re-checked here: a Recents transition or Stop handled on main since the background check wins.
            if (!canShow()) return@post
            deferred = null
            apply(frame, lines)
        }
    }

    private fun apply(frame: Bitmap, lines: List<OcrLine>) {
        this.frame = frame
        shownLines = lines
        anki.invalidate()
        overlay.update(frame.width, frame.height, lines, onOutside = { clearSelection() }) { hit -> onTap(lines, hit) }
        updateFurigana()
    }

    /** The "Furigana over game text" setting changed: show or hide the readings on the lines now on screen. */
    fun onFuriganaSettingChanged() {
        main.post {
            held = emptyList()
            updateFurigana()
        }
    }

    /**
     * Main thread only. Lines read again keep the readings already drawn ([carryReadings]); new lines get theirs from the
     * dictionary off-thread, dropped if the lines moved on meanwhile.
     */
    private fun updateFurigana() {
        val seq = ++furiganaSeq
        furiganaJob?.cancel()
        furiganaJob = null
        val lines = shownLines
        if (!furiganaEnabled() || lines.isEmpty()) {
            held = emptyList()
            showReadings(emptyList())
            return
        }
        val (kept, fresh) = carryReadings(held, lines)
        held = kept
        showReadings(kept.flatMap { it.marks })
        if (fresh.isEmpty()) return
        furiganaJob = scope.launch(Dispatchers.Default) {
            val added = try {
                fresh.map { p -> HeldReadings(p.line, readings.marksFor(listOf(p.line)) { ensureActive() }, p.votes) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: SQLiteException) {
                Log.e(LOG_TAG, "furigana lookup failed", e)
                emptyList()
            } catch (e: IllegalStateException) {
                Log.e(LOG_TAG, "furigana lookup failed", e)
                emptyList()
            }
            main.post {
                if (seq == furiganaSeq) {
                    held = kept + added
                    showReadings(held.flatMap { it.marks })
                }
            }
        }
    }

    override fun closePopup() {
        main.post { clearSelection() }
    }

    override fun clear() {
        main.post {
            tapSeq++
            furiganaSeq++
            furiganaJob?.cancel()
            furiganaJob = null
            held = emptyList()
            shownLines = emptyList()
            anki.invalidate()
            setPopup(null)
            frame = null
            deferred = null
            overlay.dismiss()
        }
    }

    override fun requestConsent() {
        context.startActivity(
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(MainActivity.EXTRA_REQUEST_CONSENT, true)
        )
    }

    private fun clearSelection() {
        tapSeq++
        setPopup(null)
        overlay.closePopup()
        deferred?.let { d -> deferred = null; if (d.canShow()) apply(d.frame, d.lines) }
    }

    private fun onTap(lines: List<OcrLine>, hit: Hit) {
        val line = lines.getOrNull(hit.lineIndex) ?: return
        val seq = ++tapSeq
        val frameWidth = frame?.width ?: 0
        scope.launch(Dispatchers.Default) {
            val results = try { lookup.at(line.text, hit.charIndex) } catch (e: Exception) {
                Log.e(LOG_TAG, "lookup failed", e); emptyList()
            }
            main.post {
                if (seq != tapSeq || frame == null) return@post
                if (results.isEmpty()) { clearSelection(); return@post }
                showEntry(line, hit, results, lines, frameWidth)
            }
        }
    }

    /** Shows the popup at once with Add disabled; the AnkiDroid check fills in the state afterwards. */
    private fun showEntry(line: OcrLine, hit: Hit, results: List<LookupResult>, lines: List<OcrLine>, frameWidth: Int) {
        lateinit var p: EntryPopup
        p = EntryPopup(context, results, AddState.CHECKING, onAdd = { r -> add(p, line, hit, r) }, audio = audio, audioScope = scope, isKnown = known::isKnown)
        p.onClose = { clearSelection() }
        p.onIndexChanged = { r ->
            overlay.highlight(hit, r.matched.length)
            p.setAddState(AddState.CHECKING)
            check(p, r)
        }
        setPopup(p)
        overlay.highlight(hit, results[0].matched.length)
        overlay.showPopup(p.view, near(line, hit.charIndex, results[0].matched.length)) { clearSelection() }
        check(p, results[0])
        translate(p, lines, hit.lineIndex, frameWidth)
    }

    /**
     * Translates the text block the tapped line belongs to (grouped as in [TextBlocks]) and shows it under the entry,
     * with recent translations as context. Off unless an engine is set up; the translation cache serves a re-tap.
     */
    private fun translate(p: EntryPopup, lines: List<OcrLine>, lineIndex: Int, frameWidth: Int) {
        if (!translation.settings.showInPopup) return
        scope.launch(Dispatchers.IO) {
            if (!translation.canTranslate()) return@launch
            main.post { if (popup === p) p.setTranslation(LineTranslation.Pending) }
            val shown = lineTranslation { translation.translateText(TextBlocks.around(lines, lineIndex, frameWidth).text) }
            main.post { if (popup === p) p.setTranslation(shown) }
        }
    }

    /** Background AnkiDroid check; ignored if the user moved on (other word, other entry, closed). */
    private fun check(p: EntryPopup, r: LookupResult) {
        val seq = tapSeq
        scope.launch {
            val (s, l) = anki.state(r)
            main.post { if (seq == tapSeq && popup === p && p.current() === r) p.setAddState(s, l) }
        }
    }

    private fun near(line: OcrLine, start: Int, length: Int): RectF {
        val end = (start + length).coerceAtMost(line.chars.size)
        val boxes = line.chars.subList(start.coerceAtMost(end), end).map { it.box }
        if (boxes.isEmpty()) return RectF(line.box.left, line.box.top, line.box.right, line.box.bottom)
        return RectF(boxes.minOf { it.left }, boxes.minOf { it.top }, boxes.maxOf { it.right }, boxes.maxOf { it.bottom })
    }

    private fun add(p: EntryPopup, line: OcrLine, hit: Hit, r: LookupResult) {
        val shot = frame ?: return
        scope.launch {
            val added = anki.add(r, line.text, hit.charIndex, shot, voiceLine())
            main.post {
                if (popup !== p || p.current() !== r) return@post
                if (added) p.setAddState(AddState.ADDED) else p.setAddState(AddState.UNAVAILABLE, "Add failed")
            }
        }
    }
}

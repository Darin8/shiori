package app.shiori.overlay

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.SpannableStringBuilder
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import app.shiori.audio.WordAudio
import app.shiori.dict.LookupResult
import app.shiori.dict.TermEntry
import app.shiori.dict.distinctPositions
import app.shiori.dict.groupFrequencies
import app.shiori.dict.isCommon
import app.shiori.dict.isFormsRow
import app.shiori.dict.senseNumber
import app.shiori.ui.Sumi
import app.shiori.ui.SumiPalette
import app.shiori.ui.dpFloor
import kotlin.math.log10
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A popup root whose total height can be capped so its content scrolls. */
interface HeightLimited { fun limitHeight(px: Int?) }

enum class AddState { CHECKING, READY, ADDING, DUPLICATE, ADDED, UNAVAILABLE }

/** Pure add-button state: a press only counts from READY and immediately moves to ADDING. */
class AddGate(var state: AddState) {
    /** True when this press should start an add. */
    fun press(): Boolean {
        if (state != AddState.READY) return false
        state = AddState.ADDING
        return true
    }
}

/** The line translation shown at the bottom of the popup. */
sealed interface LineTranslation {
    data object Hidden : LineTranslation
    data object Pending : LineTranslation
    data class Done(val text: String) : LineTranslation
    data class Failed(val reason: String) : LineTranslation
}

/** How common a word is, 0.05..1, from its frequency rank: fill = clamp(1 - log10(rank) / 5, 0.05, 1). */
fun commonness(rank: Int): Float = (1f - log10(rank.coerceAtLeast(1).toFloat()) / 5f).coerceIn(0.05f, 1f)

/** Dictionary card shown near the tapped word, Sumi glass style. Plain views, no layout resources. */
class EntryPopup(
    private val context: Context,
    private val results: List<LookupResult>,
    addState: AddState,
    private val onAdd: (LookupResult) -> Unit,
    unavailableLabel: String? = null,
    /** Colours: the phone's setting over a game, the reader's own theme in the reader. */
    private val pal: SumiPalette = Sumi.palette(context),
    /** Fixed width in px; null is the overlay's width (40% of the screen, at least 300dp). */
    widthOverridePx: Int? = null,
    /** How much of the screen height the card may take before its glossary scrolls. */
    private val maxHeightFraction: Float = 0.55f,
    /** Word audio and the scope its lookups and playback run in; without them the card has no play button. */
    private val audio: WordAudio? = null,
    private val audioScope: CoroutineScope? = null,
    /** The entry page: the card grows to its content (the page scrolls, not the card) and the header shows a Common badge. */
    private val pageLayout: Boolean = false,
    /** Whether the word (expression, reading) is one the user already knows; known words get a chip beside the headword. */
    private val isKnown: (expression: String, reading: String) -> Boolean = { _, _ -> false },
) {
    var onIndexChanged: ((LookupResult) -> Unit)? = null
    var onAddStateChanged: ((AddState) -> Unit)? = null
    var onClose: (() -> Unit)? = null

    private var index = 0
    private val gate = AddGate(addState)
    private val state get() = gate.state
    private var unavailable = unavailableLabel

    private val metrics = context.resources.displayMetrics
    private val density = metrics.density
    private fun dp(v: Int) = context.dpFloor(v)

    /** Fixed popup width in px (content never changes it). */
    val widthPx = widthOverridePx ?: popupWidth(metrics.widthPixels, density)

    private val regular = Sumi.font(context, 400)
    private val semibold = Sumi.font(context, 600)

    private val headword = RubyView(context).apply { setTypeface(semibold) }
    private val knownChip = text(11f, pal.onTertiaryContainer, 600).apply {
        text = "Known"
        gravity = Gravity.CENTER
        setPadding(dp(8), dp(2), dp(8), dp(2))
        background = GradientDrawable().apply { cornerRadius = dp(Sumi.XS.toInt()).toFloat(); setColor(pal.tertiaryContainer) }
        visibility = View.GONE
    }
    private val meta = ChipFlow(context, dp(10), dp(2)).apply { clipChildren = false }
    private val pitchRow = ChipFlow(context, dp(14), dp(2)).apply { visibility = View.GONE }
    private val status = text(11f, pal.onSurfaceVariant)
    private val glossary = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private val translationRule = View(context).apply { setBackgroundColor(pal.outlineVariant); visibility = View.GONE }
    private val translationText = text(14f, pal.onSurface).apply {
        visibility = View.GONE
        setLineSpacing(0f, 1.1f)
    }
    private val prev = stepButton("‹") { step(-1) }
    private val next = stepButton("›") { step(1) }
    private val counter = text(12f, pal.onSurfaceVariant).apply { gravity = Gravity.CENTER; setPadding(dp(4), 0, dp(4), 0) }
    private val stepper = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        translationX = -dp(5).toFloat()
        addView(prev, LinearLayout.LayoutParams(dp(40), dp(40)))
        addView(counter, LinearLayout.LayoutParams(-2, -2))
        addView(next, LinearLayout.LayoutParams(dp(40), dp(40)))
    }
    private val playButton = stepButton("▶") { playAudio() }.apply {
        visibility = View.GONE
        contentDescription = "Play pronunciation"
    }
    private var audioCheck: Job? = null
    private val addButton = text(14f, pal.onPrimary).apply {
        Sumi.styleButton(this, pal, Sumi.Style.FILLED, padDp = 16)
        setOnClickListener { press() }
    }

    /** ScrollView whose height is capped from outside. */
    private class CappedScroll(context: Context) : ScrollView(context) {
        var maxH = Int.MAX_VALUE
        override fun onMeasure(w: Int, h: Int) {
            super.onMeasure(w, MeasureSpec.makeMeasureSpec(maxH, MeasureSpec.AT_MOST))
        }
    }

    /** The popup window's root: fixed width, optional cap on its total height (set when the card must avoid text). */
    private inner class PopupView : LinearLayout(context), HeightLimited {
        override fun limitHeight(px: Int?) {
            maxTotalHeight = px ?: Int.MAX_VALUE
            // The card reads the cap in its own onMeasure, which a requestLayout on this view alone would skip.
            for (i in 0 until childCount) getChildAt(i).forceLayout()
            requestLayout()
        }
        var maxTotalHeight = Int.MAX_VALUE
        override fun onMeasure(w: Int, h: Int) {
            // Fixed width regardless of the parent's spec or the content.
            super.onMeasure(MeasureSpec.makeMeasureSpec(widthPx, MeasureSpec.EXACTLY), h)
        }
    }

    /** The definitions: everything under the header scrolls, with a scrollbar and a fading edge showing there is more. */
    private val scroll = CappedScroll(context).apply {
        addView(glossary)
        isVerticalScrollBarEnabled = true
        scrollBarStyle = View.SCROLLBARS_OUTSIDE_OVERLAY
        isScrollbarFadingEnabled = false
        isVerticalFadingEdgeEnabled = true
        setFadingEdgeLength(dp(28))
        overScrollMode = View.OVER_SCROLL_NEVER
        clipToPadding = false
        setPadding(0, 0, dp(8), 0)
        // The card doesn't clip its children (the pager sticks out left), so clip the definitions to their own area.
        addOnLayoutChangeListener { v, l, t, r, b, _, _, _, _ -> v.clipBounds = android.graphics.Rect(0, 0, r - l, b - t) }
    }

    val view: View
    private val popupView = PopupView()

    /** Caps the window's total height (px, shadow padding included) so the glossary scrolls; null lifts the cap. */
    fun limitHeight(px: Int?) = popupView.limitHeight(px)

    init {
        require(results.isNotEmpty()) { "EntryPopup needs at least one result" }
        // Headword takes the width left beside Add (RubyView wraps, never clips); Add is pinned top right.
        val head = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.TOP
            addView(headword, LinearLayout.LayoutParams(0, -2, 1f).apply { topMargin = dp(2) })
            addView(knownChip, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(8); topMargin = dp(8) })
            addView(playButton, LinearLayout.LayoutParams(dp(40), dp(40)).apply { leftMargin = dp(8) })
            addView(addButton, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(4) })
        }
        val maxCardDefault = if (pageLayout) Int.MAX_VALUE else (metrics.heightPixels * maxHeightFraction).toInt()
        val card = object : LinearLayout(context) {
            override fun onMeasure(w: Int, h: Int) {
                val cap = popupView.maxTotalHeight
                val maxCard = if (cap == Int.MAX_VALUE) {
                    maxCardDefault
                } else {
                    minOf(maxCardDefault, (cap - 2 * dp(SHADOW_PAD_DP)).coerceAtLeast(0))
                }
                scroll.maxH = Int.MAX_VALUE
                scroll.forceLayout() // maxH is not part of the measure spec, so bypass the measure cache
                super.onMeasure(w, h)
                // measuredHeight is clamped to the parent's spec, so add the children up by hand.
                var fixed = paddingTop + paddingBottom
                for (i in 0 until childCount) {
                    val c = getChildAt(i)
                    if (c === scroll || c.visibility == View.GONE) continue
                    fixed += c.measuredHeight + (c.layoutParams as MarginLayoutParams).topMargin
                }
                val scrollTop = (scroll.layoutParams as MarginLayoutParams).topMargin
                if (fixed + scrollTop + scroll.measuredHeight > maxCard) {
                    scroll.maxH = (maxCard - fixed - scrollTop).coerceAtLeast(dp(48))
                    scroll.forceLayout()
                    super.onMeasure(w, h)
                }
            }
        }.apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(12), dp(18), dp(12))
            background = GradientDrawable().apply {
                cornerRadius = dp(Sumi.M.toInt()).toFloat()
                setColor(pal.surfaceContainerHigh)
                setStroke(dp(1), pal.outlineVariant)
            }
            elevation = dp(8).toFloat()
            clipChildren = false // the pager's inset pill is nudged left so its glyphs line up with the headword
            clipToPadding = false
            addView(head)
            addView(pitchRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(2) })
            addView(meta, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(2) })
            addView(status, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(2) })
            addView(scroll, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
            addView(translationRule, LinearLayout.LayoutParams(-1, 1).apply { topMargin = dp(10) })
            addView(translationText, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        }
        view = popupView.apply {
            val shadowPad = dp(SHADOW_PAD_DP) // room for the shadow
            setPadding(shadowPad, shadowPad, shadowPad, shadowPad)
            addView(card, LinearLayout.LayoutParams(-1, -2))
        }
        bind()
    }

    fun current(): LookupResult = results[index]

    /** Shows (or hides) the translation of the OCR line under the entry. Main thread. */
    fun setTranslation(t: LineTranslation) {
        val shown = t != LineTranslation.Hidden
        translationRule.visibility = if (shown) View.VISIBLE else View.GONE
        translationText.visibility = if (shown) View.VISIBLE else View.GONE
        when (t) {
            LineTranslation.Hidden -> translationText.text = ""
            LineTranslation.Pending -> { translationText.text = "Translating…"; translationText.setTextColor(pal.onSurfaceVariant) }
            is LineTranslation.Done -> { translationText.text = t.text; translationText.setTextColor(pal.onSurface) }
            is LineTranslation.Failed -> { translationText.text = t.reason; translationText.setTextColor(pal.onSurfaceVariant) }
        }
        translationText.contentDescription = if (t is LineTranslation.Done) "Line translation: ${t.text}" else null
    }

    val addState: AddState get() = state

    /** Presses the Add button as a tap would. */
    fun pressAdd() = press()

    fun setAddState(state: AddState, unavailableLabel: String? = null) {
        gate.state = state
        this.unavailable = unavailableLabel
        bindAdd()
    }

    /** Gamepad: A adds, left/right step, up/down scroll the definitions (only while they can), B closes. Returns true when the key was used. */
    fun onKey(keyCode: Int): Boolean = when (keyCode) {
        KeyEvent.KEYCODE_BUTTON_A -> {
            press()
            true
        }
        KeyEvent.KEYCODE_DPAD_UP -> scrollDefinitions(-1)
        KeyEvent.KEYCODE_DPAD_DOWN -> scrollDefinitions(1)
        KeyEvent.KEYCODE_DPAD_LEFT -> { step(-1); true }
        KeyEvent.KEYCODE_DPAD_RIGHT -> { step(1); true }
        KeyEvent.KEYCODE_BUTTON_B -> { onClose?.invoke(); true }
        else -> false
    }

    /** Scrolls the definitions by most of a screenful of the scroll area; false when they cannot move that way. */
    private fun scrollDefinitions(direction: Int): Boolean {
        if (!scroll.canScrollVertically(direction)) return false
        scroll.smoothScrollBy(0, direction * maxOf(dp(48), scroll.height * 3 / 4))
        return true
    }

    private fun press() {
        if (gate.press()) {
            bindAdd()
            onAdd(current())
        }
    }

    private fun step(delta: Int) {
        if (results.size < 2) return
        index = (index + delta + results.size) % results.size
        bind()
        onIndexChanged?.invoke(current())
    }

    private fun bind() {
        val r = current()
        val e = r.entry
        val g = glossarySenses(e.glossaryJson)

        headword.set(furiganaSegments(e.expression, e.reading), 22f * metrics.scaledDensity, pal.onSurface, pal.onSurfaceVariant)

        knownChip.visibility = if (isKnown(e.expression, e.reading)) View.VISIBLE else View.GONE
        bindPitch(r)
        bindAudio(e)

        meta.removeAllViews()
        // Pager first (left), then one badge per frequency dictionary: label and value(s), no bar.
        if (results.size > 1) meta.addView(stepper)
        if (pageLayout && r.isCommon) meta.addView(text(11f, pal.tertiary, 600).apply { text = "Common" })
        for ((name, value) in groupFrequencies(r.frequencies)) {
            meta.addView(freqGroup(name.replace(Regex("v\\d.*$"), ""), value))
        }
        if (g.partsOfSpeech.isNotEmpty()) {
            meta.addView(text(11f, pal.onSurfaceVariant).apply { text = g.partsOfSpeech.joinToString(" ") })
        }
        r.inflection?.let { chain -> meta.addView(text(11f, pal.onSurfaceVariant).apply { text = chain }) }

        glossary.removeAllViews()
        if (results.map { it.entry.dictionary }.distinct().size > 1) {
            glossary.addView(
                text(11f, pal.onSurfaceVariant).apply { text = e.dictionary.substringBefore(" [").removeSuffix(".org") },
                LinearLayout.LayoutParams(-2, -2).apply { bottomMargin = dp(3) },
            )
        }
        val rows = r.senses.filter { !it.isFormsRow }
        // A per-sense dictionary (JMdict) numbers its rows in their tags; a single unnumbered JMdict row is told apart by
        // having its tags only in the row (Jitendex keeps its part-of-speech and sense tags inside the glossary).
        val perSense = rows.size > 1 || rows.firstOrNull()?.let { row ->
            row.senseNumber != null ||
                (g.partsOfSpeech.isEmpty() && g.senses.all { it.tags.isEmpty() } && row.definitionTags.any { it.toIntOrNull() == null })
        } == true
        if (perSense) {
            addSenseRows(rows)
            r.senses.firstOrNull { it.isFormsRow }?.let { addForms(it) }
        } else {
            g.senses.forEachIndexed { i, s ->
                val sb = SpannableStringBuilder()
                if (s.tags.isNotEmpty()) appendTags(sb, s.tags)
                sb.append(s.glosses.joinToString("; "))
                glossary.addView(numbered("${i + 1}.", sb), LinearLayout.LayoutParams(-1, -2).apply { topMargin = if (i == 0) 0 else dp(4) })
            }
        }
        scroll.scrollTo(0, 0)
        counter.text = "${index + 1}/${results.size}"
        bindAdd()
    }

    /** One notation per distinct pitch pattern, under the headword. */
    private fun bindPitch(r: LookupResult) {
        pitchRow.removeAllViews()
        val reading = r.entry.reading
        for (position in distinctPositions(r.pitches)) {
            pitchRow.addView(PitchView(context, reading, position, pal.onSurface, pal.onSurfaceVariant, regular, 15f * metrics.scaledDensity))
        }
        pitchRow.visibility = if (pitchRow.childCount == 0) View.GONE else View.VISIBLE
    }

    /** Shows the play button only once the pack is known to have a clip for this word. */
    private fun bindAudio(e: TermEntry) {
        audioCheck?.cancel()
        playButton.visibility = View.GONE
        val player = audio ?: return
        val scope = audioScope ?: return
        audioCheck = scope.launch {
            val found = player.hasClip(e.expression, e.reading)
            withContext(Dispatchers.Main) { if (found) playButton.visibility = View.VISIBLE }
        }
    }

    private fun playAudio() {
        val player = audio ?: return
        val e = current().entry
        audioScope?.launch {
            if (!player.play(e.expression, e.reading)) {
                withContext(Dispatchers.Main) { Toast.makeText(context, "Couldn't play the pronunciation", Toast.LENGTH_SHORT).show() }
            }
        }
    }

    private fun appendTags(sb: SpannableStringBuilder, tags: List<String>) {
        if (tags.isEmpty()) return
        val start = sb.length
        sb.append(tags.joinToString(" ")).append("  ")
        sb.setSpan(android.text.style.ForegroundColorSpan(pal.onSurfaceVariant), start, sb.length, 0)
        sb.setSpan(android.text.style.RelativeSizeSpan(0.8f), start, sb.length, 0)
    }

    /** [number] in a fixed column (none when null: the text takes the full width) and [body] beside it. */
    private fun numbered(number: String?, body: CharSequence, numberWidthDp: Int = 24): View = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        if (number != null) {
            addView(
                text(15f, pal.onSurfaceVariant).apply { this.text = number; setLineSpacing(0f, 1.0f) },
                LinearLayout.LayoutParams(dp(numberWidthDp), -2),
            )
        }
        addView(
            text(15f, pal.onSurface).apply { this.text = body; setLineSpacing(0f, 1.0f) },
            LinearLayout.LayoutParams(0, -2, 1f),
        )
    }

    /** One numbered item per row: number, muted part-of-speech and usage tags, definition lines, then "see: …" lines. A lone sense has no number. */
    private fun addSenseRows(rows: List<TermEntry>) {
        // The number column is as wide as the longest label ("10." needs more than "1.").
        val widest = rows.indices.maxOf { i -> (rows[i].senseNumber ?: (i + 1)).toString().length }
        val numberWidthDp = 24 + 9 * (widest - 1)
        rows.forEachIndexed { i, row ->
            val lines = glossaryPlainLines(row.glossaryJson)
            val definitions = glossaryDefinitionLines(row.glossaryJson).ifEmpty { lines }
            val sb = SpannableStringBuilder()
            appendTags(sb, row.definitionTags.filter { it.toIntOrNull() == null })
            sb.append(definitions.joinToString("; "))
            for (ref in lines.filter { it !in definitions }) {
                val start = sb.length
                sb.append("\n").append(ref)
                sb.setSpan(android.text.style.ForegroundColorSpan(pal.onSurfaceVariant), start, sb.length, 0)
                sb.setSpan(android.text.style.RelativeSizeSpan(0.85f), start, sb.length, 0)
            }
            val number = if (rows.size > 1) "${row.senseNumber ?: (i + 1)}." else null
            glossary.addView(numbered(number, sb, numberWidthDp), LinearLayout.LayoutParams(-1, -2).apply { topMargin = if (i == 0) 0 else dp(4) })
        }
    }

    /** The `forms` row of a per-sense dictionary: "Also written: 猫, ネコ". */
    private fun addForms(row: TermEntry) {
        val forms = glossaryPlainLines(row.glossaryJson)
        if (forms.isEmpty()) return
        glossary.addView(
            text(12f, pal.onSurfaceVariant).apply { text = "Also written: " + forms.joinToString(", ") },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) },
        )
    }

    private fun bindAdd() {
        val look = when (state) {
            AddState.CHECKING -> AddLook("…", Sumi.Style.TONAL, null)
            AddState.READY -> AddLook("Add", Sumi.Style.FILLED, null)
            AddState.ADDING -> AddLook("Adding", Sumi.Style.TONAL, null)
            AddState.DUPLICATE -> AddLook("In Anki", Sumi.Style.OUTLINED, pal.onSurface)
            AddState.ADDED -> AddLook("Added", Sumi.Style.OUTLINED, pal.tertiary)
            AddState.UNAVAILABLE -> AddLook("!", Sumi.Style.TEXT, pal.onSurfaceVariant)
        }
        addButton.text = look.label
        Sumi.styleButton(addButton, pal, look.style, padDp = 16, labelColor = look.color)
        addButton.isEnabled = state == AddState.READY
        status.text = if (state == AddState.UNAVAILABLE) unavailable ?: "Anki unavailable" else ""
        status.visibility = if (status.text.isEmpty()) View.GONE else View.VISIBLE
        onAddStateChanged?.invoke(state)
    }

    private class AddLook(val label: String, val style: Sumi.Style, val color: Int?)

    private fun text(sp: Float, color: Int, weight: Int = 400) = TextView(context).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
        setTextColor(color)
        typeface = if (weight >= 600) semibold else regular
    }

    private fun freqGroup(name: String, ranks: String): View =
        LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(text(11f, pal.onSurfaceVariant).apply { text = name })
            addView(
                text(11f, pal.onSurface).apply { text = ranks },
                LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(5) },
            )
        }

    /** Compact pager button: 30dp visible pill inside a 40dp touch target. */
    private fun stepButton(label: String, onClick: () -> Unit) = TextView(context).apply {
        text = label
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        setTextColor(pal.onSurface)
        typeface = regular
        gravity = Gravity.CENTER
        background = android.graphics.drawable.InsetDrawable(
            GradientDrawable().apply { cornerRadius = dp(Sumi.S.toInt()).toFloat(); setColor(pal.surfaceContainerHighest) }, dp(5),
        )
        setOnClickListener { onClick() }
    }

    companion object {
        /** Transparent padding around the card inside the popup window. */
        const val SHADOW_PAD_DP = 8
    }
}

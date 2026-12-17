package io.github.jamir_boop.dictatebubble

import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.StateListDrawable
import android.text.InputType
import android.text.SpannableString
import android.text.TextUtils
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.View
import android.view.Window
import android.widget.Button
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.text.DateFormat
import java.time.Instant
import java.util.Date

internal fun configFromForm(stored: Config, transcription: Provider, language: String, cleanupEnabled: Boolean,
    cleanup: Provider, prompt: String) = Config(transcription, language, cleanupEnabled,
    if (cleanupEnabled) cleanup else stored.cleanup, if (cleanupEnabled) prompt else stored.prompt)

// DONE: delivered, but the stored note does not say how (for example an insertion error).
internal enum class DictationState { INSERTED, COPIED, DONE, SENDING, WILL_RETRY, FAILED, RECORDING }

// History stores these note texts (strings.xml, en and es); HelpersTest checks that they still match.
internal val insertedNotes = setOf("inserted with input connection", "insertado con la conexión de entrada",
    "inserted with ACTION_SET_TEXT", "insertado con ACTION_SET_TEXT")
internal val copiedNotes = setOf("copied to clipboard", "copiado al portapapeles")

// History stores the destination as the last line, in the language used at delivery.
internal fun Item.recoveryTime(): String? {
    val destination = note.substringAfterLast('\n')
    return when {
        destination == "recovered automatically, copied to clipboard" -> ""
        destination.startsWith("recovered automatically, copied to clipboard at ") -> destination.substringAfter(" at ")
        destination.startsWith("recuperado automáticamente, copiado al portapapeles a las ") -> destination.substringAfter(" a las ")
        else -> null
    }
}

internal fun itemState(item: Item, willRetry: Boolean = item.pendingRetry(System.currentTimeMillis())) = when (item.status) {
    Status.RECORDING -> DictationState.RECORDING
    Status.RECORDED, Status.TRANSCRIBING -> DictationState.SENDING
    Status.FAILED -> if (willRetry) DictationState.WILL_RETRY else DictationState.FAILED
    Status.DONE -> when (item.note.substringAfterLast('\n')) {
        in insertedNotes -> DictationState.INSERTED
        in copiedNotes -> DictationState.COPIED
        else -> if (item.recoveryTime() != null) DictationState.COPIED else DictationState.DONE
    }
}

// Failed and will-retry items; recovered ones stay in All and on Home.
internal fun needsAttention(item: Item) = item.status == Status.FAILED

// Log entries start with Instant.toString(); entries without it keep their whole text.
internal fun logEntry(entry: String): Pair<Instant?, String> {
    val stamp = entry.substringBefore(' ')
    return try {
        Instant.parse(stamp) to entry.substringAfter(' ')
    } catch (_: Exception) {
        null to entry
    }
}

internal fun rowTextLines(context: Context) = if (context.resources.configuration.fontScale >= 1.3f) 4 else 2

internal fun panel(context: Context, color: Int = R.color.panel, stroke: Int = R.color.border) = GradientDrawable().apply {
    setColor(context.getColor(color))
    cornerRadius = context.dp(12).toFloat()
    setStroke(1, context.getColor(stroke))
}

internal fun text(context: Context, size: Float = 16f, color: Int = R.color.text) = TextView(context).apply {
    textSize = size
    setTextColor(context.getColor(color))
}

internal fun sectionTitle(context: Context, title: Int) = text(context, 12f, R.color.ink2).apply {
    setText(title)
    typeface = Typeface.DEFAULT_BOLD
    letterSpacing = .1f
    isAccessibilityHeading = true
    setPadding(0, context.dp(16), 0, context.dp(4))
    minHeight = context.dp(48)
    gravity = Gravity.CENTER_VERTICAL
}

internal fun column(context: Context, vertical: Boolean = true) = LinearLayout(context).apply {
    orientation = if (vertical) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
}

internal fun icon(context: Context, resource: Int, description: String? = null, action: (() -> Unit)? = null) = ImageButton(context).apply {
    setImageResource(resource)
    contentDescription = description
    setColorFilter(context.getColor(R.color.text))
    background = GradientDrawable().apply {
        cornerRadius = context.dp(8).toFloat()
        if (resource == R.drawable.ic_copy || resource == R.drawable.ic_retry) setColor(context.getColor(R.color.raise))
    }
    layoutParams = LinearLayout.LayoutParams(context.dp(48), context.dp(48))
    if (action != null) setOnClickListener { context.app.safe(description.orEmpty(), action) }
}

internal fun actionButton(context: Context, title: Int, primary: Boolean = false, action: () -> Unit) = Button(context).apply {
    setText(title)
    textSize = 14f
    isAllCaps = false
    setSingleLine(false)
    minHeight = context.dp(48)
    setPadding(context.dp(16), 0, context.dp(16), 0)
    stateListAnimator = null
    setTextColor(context.getColor(if (primary) R.color.onGold else R.color.text))
    background = GradientDrawable().apply {
        cornerRadius = context.dp(8).toFloat()
        if (primary) setColor(context.getColor(R.color.gold)) else setStroke(1, context.getColor(R.color.line2))
    }
    setOnClickListener { context.app.safe(context.getString(title), action) }
}

// Copies on tap and shows a check for 2 s, like the row Copy icon.
internal fun copyButton(context: Context, title: Int, primary: Boolean = false, text: () -> String): Button {
    lateinit var button: Button
    val reset = Runnable { button.setCompoundDrawablesRelativeWithIntrinsicBounds(0, 0, 0, 0) }
    button = actionButton(context, title, primary) {
        context.app.copy(text(), showToast = false)
        button.removeCallbacks(reset)
        button.setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_check, 0, 0, 0)
        @Suppress("DEPRECATION")
        button.announceForAccessibility(context.getString(R.string.copied_announcement))
        button.postDelayed(reset, 2_000)
    }
    button.compoundDrawableTintList = ColorStateList.valueOf(button.currentTextColor)
    return button
}

internal fun labeledField(parent: LinearLayout, title: Int, value: String, helper: Int? = null,
    type: Int = InputType.TYPE_CLASS_TEXT) = EditText(parent.context).apply {
    id = View.generateViewId()
    isSaveEnabled = false
    importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
    if (type and InputType.TYPE_TEXT_FLAG_MULTI_LINE == 0) setSingleLine(true)
    inputType = type
    filters = emptyArray() // Avoid the platform single-line length limit on stored credentials.
    setTextColor(context.getColor(R.color.text))
    textSize = 16f
    setText(value)
    minHeight = context.dp(48)
    background = StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_focused), panel(context, stroke = R.color.gold).apply { cornerRadius = context.dp(8).toFloat() })
        addState(intArrayOf(), panel(context).apply { cornerRadius = context.dp(8).toFloat() })
    }
    setPadding(context.dp(16), context.dp(12), context.dp(16), context.dp(12))
    val fieldId = id
    text(context, 14f, R.color.ink2).apply {
        setText(title)
        labelFor = fieldId
        setPadding(0, context.dp(8), 0, context.dp(4))
        parent.addView(this)
    }
    parent.addView(this)
    if (helper != null) parent.addView(text(context, 13f, R.color.ink2).apply {
        setText(helper)
        setPadding(0, context.dp(4), 0, 0)
    })
}

internal fun rowButton(context: Context, label: String, chevron: Boolean = false,
    action: () -> Unit) =
    Button(context).apply {
        text = label
        isAllCaps = false
        stateListAnimator = null
        textSize = 16f
        gravity = Gravity.START or Gravity.CENTER_VERTICAL
        setSingleLine(false)
        minHeight = context.dp(48)
        setPadding(context.dp(12), context.dp(8), context.dp(12), context.dp(8))
        setTextColor(context.getColor(R.color.text))
        background = panel(context).apply { cornerRadius = context.dp(8).toFloat() }
        if (chevron) setCompoundDrawablesRelativeWithIntrinsicBounds(0, 0, R.drawable.ic_chevron, 0)
        setOnClickListener { context.app.safe(label, action) }
    }

private val httpStatus = Regex("""HTTP (\d{3})\b""")

internal fun failureSentence(error: String, networkFailure: Boolean): Pair<Int, String?> {
    if (networkFailure) return R.string.server_unreachable to null
    val code = httpStatus.find(error)?.groupValues?.get(1) ?: return R.string.transcription_failed to null
    return when {
        code == "401" || code == "403" -> R.string.server_refused_key
        code.startsWith('5') -> R.string.server_failed
        else -> R.string.server_error
    } to code
}

internal class DictationRow(context: Context) : LinearLayout(context) {
    private val body = text(context)
    private val meta = text(context, 14f, R.color.muted)
    private val note = text(context, 13f, R.color.muted)
    private val copy = icon(context, R.drawable.ic_copy)
    private val retry = icon(context, R.drawable.ic_retry)
    private val resetCopy = Runnable { copy.setImageResource(R.drawable.ic_copy) }
    private val timeFormat = DateFormat.getTimeInstance(DateFormat.SHORT)
    private lateinit var item: Item
    private var willRetry = false
    private var failureWithText: String? = null

    init {
        setPadding(0, context.dp(16), 0, context.dp(13))
        body.maxLines = rowTextLines(context)
        body.ellipsize = TextUtils.TruncateAt.END
        meta.setPadding(0, context.dp(8), 0, 0)
        addView(column(context).apply {
            addView(body)
            addView(meta)
            addView(note)
        }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        addView(column(context).apply {
            addView(copy)
            addView(retry)
        })
        retry.setOnClickListener { context.app.safe("Retry dictation") { context.app.dictation.retry(item.id) } }
        copy.setOnClickListener {
            context.app.safe("Copy dictation") {
                context.app.copy(item.text, showToast = false)
                copy.removeCallbacks(resetCopy)
                copy.setImageResource(R.drawable.ic_check)
                @Suppress("DEPRECATION")
                copy.announceForAccessibility(context.getString(R.string.copied_announcement))
                copy.postDelayed(resetCopy, 2_000)
            }
        }
        // Keep the full error, provider and insertion notes available without crowding Recent.
        setOnClickListener { context.app.safe("Dictation details") { showDetails() } }
    }

    private fun showDetails() {
        val shown = item
        val dialog = Dialog(context).apply { requestWindowFeature(Window.FEATURE_NO_TITLE) }
        val content = column(context).apply {
            addView(text(context, 14f, R.color.muted).apply { text = meta.text })
            if (body.text.isNotEmpty()) addView(text(context).apply {
                text = body.text
                setTextColor(body.textColors)
                setTextIsSelectable(true)
                setPadding(0, context.dp(8), 0, 0)
            })
            val triesLeft = (3 - shown.autoRetries).coerceAtLeast(1)
            listOfNotNull(failureWithText,
                if (willRetry) context.resources.getQuantityString(R.plurals.automatic_tries_left, triesLeft, triesLeft) else null).forEach {
                addView(text(context, 14f, R.color.ink2).apply { text = it; setPadding(0, context.dp(8), 0, 0) })
            }
            val details = listOf(shown.note, shown.error).filter { it.isNotEmpty() }.joinToString("\n")
            if (details.isNotEmpty()) {
                addView(View(context).apply { setBackgroundColor(context.getColor(R.color.border)) },
                    LayoutParams(LayoutParams.MATCH_PARENT, 1).apply { topMargin = context.dp(16); bottomMargin = context.dp(16) })
                addView(text(context, 13f, R.color.muted).apply { text = details; setTextIsSelectable(true) })
            }
        }
        val stack = context.resources.configuration.fontScale >= 1.5f
        val buttons = column(context, stack).apply {
            gravity = Gravity.END
            setPadding(0, context.dp(16), 0, 0)
        }
        fun add(button: View) = buttons.addView(button, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
            if (buttons.childCount > 0) if (stack) topMargin = context.dp(8) else marginStart = context.dp(8)
        })
        add(actionButton(context, R.string.close) { dialog.dismiss() }.apply {
            background = GradientDrawable().apply { cornerRadius = context.dp(8).toFloat() }
        })
        if (retry.visibility == VISIBLE) add(actionButton(context, R.string.retry) {
            context.app.dictation.retry(shown.id)
            dialog.dismiss()
        }.apply { isEnabled = retry.isEnabled; alpha = retry.alpha })
        if (shown.text.isNotEmpty()) add(copyButton(context, R.string.copy, primary = true) { shown.text })
        dialog.setContentView(column(context).apply {
            setPadding(context.dp(24), context.dp(24), context.dp(24), context.dp(24))
            // Weight lets the text scroll while the buttons stay visible.
            addView(ScrollView(context).apply {
                // The end padding gives the outside scrollbar its own gutter beside the text.
                setPadding(0, 0, context.dp(8), 0)
                scrollBarStyle = View.SCROLLBARS_OUTSIDE_OVERLAY
                addView(content)
            }, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, 1f))
            addView(buttons, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        })
        dialog.setCanceledOnTouchOutside(true)
        dialog.window?.apply {
            setBackgroundDrawable(InsetDrawable(panel(context), context.dp(16)))
            setElevation(0f)
        }
        dialog.show()
        dialog.window?.setLayout(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
    }

    fun bind(item: Item) {
        if (::item.isInitialized && this.item.id != item.id) {
            copy.removeCallbacks(resetCopy)
            resetCopy.run()
        }
        this.item = item
        // The phone font has no U+202F glyph, which the system format puts before "PM".
        val time = timeFormat.format(Date(item.createdAt)).replace('\u202F', '\u00A0')
        val state = itemState(item, context.app.dictation.willRetry(item, System.currentTimeMillis()))
        willRetry = state == DictationState.WILL_RETRY
        val failed = state == DictationState.FAILED || willRetry
        val stateText = when (state) {
            DictationState.INSERTED -> context.getString(R.string.state_inserted)
            DictationState.COPIED -> context.getString(R.string.state_copied)
            DictationState.DONE -> null
            DictationState.SENDING -> context.getString(R.string.state_sending)
            DictationState.WILL_RETRY -> context.getString(R.string.state_will_retry)
            DictationState.FAILED -> context.getString(R.string.state_failed)
            DictationState.RECORDING -> context.getString(R.string.state_recording)
        }
        val markedState = stateText?.let {
            context.getString(when (state) {
                DictationState.FAILED -> R.string.state_failure_symbol
                DictationState.SENDING, DictationState.WILL_RETRY, DictationState.RECORDING -> R.string.state_progress_symbol
                else -> R.string.state_done_symbol
            }, it)
        }
        val failedWithoutText = failed && item.text.isEmpty()
        val (sentence, code) = failureSentence(item.error, item.networkFailure)
        val failure = if (failed) context.getString(sentence, code) else ""
        failureWithText = if (failed && !failedWithoutText) failure else null
        body.text = if (failedWithoutText) failure else item.text
        // The failure sentence is not dictated text, so it does not use the text colour.
        body.setTextColor(context.getColor(if (failedWithoutText) R.color.ink2 else R.color.text))
        body.visibility = if (body.text.isEmpty()) GONE else VISIBLE
        val timing = context.getString(R.string.row_timing, time, item.durationMs / 1000.0)
        // At large font (rowTextLines) the state gets its own line, so no separator ends a line.
        meta.text = if (markedState == null) timing else SpannableString(if (body.maxLines > 2) "$timing\n$markedState"
            else context.getString(R.string.row_detail, timing, markedState)).apply {
            val color = when (state) {
                DictationState.FAILED -> R.color.red
                DictationState.SENDING, DictationState.WILL_RETRY, DictationState.RECORDING -> R.color.gold
                else -> R.color.muted
            }
            setSpan(ForegroundColorSpan(context.getColor(color)), length - markedState.length, length, 0)
        }
        note.maxLines = if (failedWithoutText) body.maxLines else Int.MAX_VALUE
        note.ellipsize = if (failedWithoutText) TextUtils.TruncateAt.END else null
        note.text = buildList {
            failureWithText?.let(::add)
            // The generic sentence says nothing about the cause, so the raw error stays for it.
            if (failedWithoutText && sentence == R.string.transcription_failed && item.error.isNotEmpty()) add(item.error)
            if (willRetry) add(context.getString(R.string.will_retry_note))
            if (item.note.lineSequence().any { it.startsWith("cleanup failed:") || it.startsWith("error de limpieza:") }) {
                add(context.getString(R.string.cleanup_failed_note))
            }
            item.recoveryTime()?.let {
                add(if (it.isEmpty()) context.getString(R.string.recovered_legacy) else context.getString(R.string.recovered_note_at, it))
            }
            if (item.status == Status.DONE && item.text.isEmpty()) add(context.getString(R.string.empty_transcript))
        }.joinToString("\n")
        note.visibility = if (note.text.isEmpty()) GONE else VISIBLE
        // The gap only matters when Copy sits above Retry; a changed margin always comes with a visibility change.
        (retry.layoutParams as LayoutParams).topMargin = if (item.text.isEmpty()) 0 else context.dp(8)
        copy.visibility = if (item.text.isEmpty()) GONE else VISIBLE
        copy.contentDescription = context.getString(R.string.copy_dictation, time)
        retry.visibility = if (failed) VISIBLE else GONE
        retry.contentDescription = context.getString(R.string.retry_dictation, time)
        retry.isEnabled = failed && context.app.dictation.canRetry(item)
        retry.alpha = if (retry.isEnabled) 1f else .45f
    }
}

package io.github.jamir_boop.dictatebubble

import android.app.AlertDialog
import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.text.SpannableString
import android.text.TextUtils
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import java.text.DateFormat
import java.util.Date

internal fun configFromForm(stored: Config, transcription: Provider, language: String, cleanupEnabled: Boolean,
    cleanup: Provider, prompt: String) = Config(transcription, language, cleanupEnabled,
    if (cleanupEnabled) cleanup else stored.cleanup, if (cleanupEnabled) prompt else stored.prompt)

internal enum class DictationState { INSERTED, COPIED, SENDING, WILL_RETRY, FAILED, RECORDING }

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
        "copied to clipboard", "copiado al portapapeles" -> DictationState.COPIED
        else -> if (item.recoveryTime() != null) DictationState.COPIED else DictationState.INSERTED
    }
}

internal fun needsAttention(item: Item) = item.status == Status.FAILED || item.recoveryTime() != null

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
    setPadding(context.dp(12), 0, context.dp(12), 0)
    background = panel(context, stroke = R.color.line2).apply { cornerRadius = context.dp(8).toFloat() }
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
    val code = httpStatus.find(error)?.groupValues?.get(1)
    return if (code != null) R.string.server_error to code else R.string.transcription_failed to null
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

    init {
        setPadding(0, context.dp(16), 0, context.dp(13))
        body.maxLines = 2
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
        setOnClickListener {
            val details = listOf(item.text, item.error, item.note).filter { it.isNotEmpty() }.joinToString("\n")
            AlertDialog.Builder(context).setTitle(meta.text).setMessage(details).setPositiveButton(android.R.string.ok, null).show()
        }
    }

    fun bind(item: Item) {
        if (::item.isInitialized && this.item.id != item.id) {
            copy.removeCallbacks(resetCopy)
            resetCopy.run()
        }
        this.item = item
        val time = timeFormat.format(Date(item.createdAt))
        val state = itemState(item, context.app.dictation.willRetry(item, System.currentTimeMillis()))
        val failed = state == DictationState.FAILED || state == DictationState.WILL_RETRY
        val stateText = context.getString(when (state) {
            DictationState.INSERTED -> R.string.state_inserted
            DictationState.COPIED -> R.string.state_copied
            DictationState.SENDING -> R.string.state_sending
            DictationState.WILL_RETRY -> R.string.state_will_retry
            DictationState.FAILED -> R.string.state_failed
            DictationState.RECORDING -> R.string.state_recording
        }, item.autoRetries)
        val markedState = context.getString(when (state) {
            DictationState.FAILED -> R.string.state_failure_symbol
            DictationState.SENDING, DictationState.WILL_RETRY, DictationState.RECORDING -> R.string.state_progress_symbol
            else -> R.string.state_done_symbol
        }, stateText)
        val failedWithoutText = failed && item.text.isEmpty()
        body.text = if (failedWithoutText) {
            val (sentence, code) = failureSentence(item.error, item.networkFailure)
            context.getString(sentence, code)
        } else item.text
        body.visibility = if (body.text.isEmpty()) GONE else VISIBLE
        body.setCompoundDrawablesRelativeWithIntrinsicBounds(
            if (state == DictationState.FAILED && item.text.isEmpty()) R.drawable.ic_warning else 0, 0, 0, 0)
        meta.text = SpannableString(context.getString(R.string.row_meta, time, item.durationMs / 1000.0, markedState)).apply {
            val color = when (state) {
                DictationState.FAILED -> R.color.red
                DictationState.INSERTED, DictationState.COPIED -> R.color.muted
                else -> R.color.gold
            }
            setSpan(ForegroundColorSpan(context.getColor(color)), length - markedState.length, length, 0)
        }
        note.maxLines = if (failedWithoutText) 2 else Int.MAX_VALUE
        note.ellipsize = if (failedWithoutText) TextUtils.TruncateAt.END else null
        note.text = buildList {
            if (item.error.isNotEmpty()) add(item.error)
            if (item.note.lineSequence().any { it.startsWith("cleanup failed:") || it.startsWith("error de limpieza:") }) {
                add(context.getString(R.string.cleanup_failed_note))
            }
            item.recoveryTime()?.let {
                add(if (it.isEmpty()) context.getString(R.string.recovered_legacy) else context.getString(R.string.recovered_note_at, it))
            }
            if (item.status == Status.DONE && item.text.isEmpty()) add(context.getString(R.string.empty_transcript))
        }.joinToString("\n")
        note.visibility = if (note.text.isEmpty()) GONE else VISIBLE
        copy.visibility = if (item.text.isEmpty()) GONE else VISIBLE
        copy.contentDescription = context.getString(R.string.copy_dictation, time)
        retry.visibility = if (failed) VISIBLE else GONE
        retry.contentDescription = context.getString(R.string.retry_dictation, time)
        retry.isEnabled = failed && context.app.dictation.canRetry(item)
        retry.alpha = if (retry.isEnabled) 1f else .45f
    }
}

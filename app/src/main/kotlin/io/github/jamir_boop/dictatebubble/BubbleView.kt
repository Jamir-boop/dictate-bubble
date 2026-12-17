package io.github.jamir_boop.dictatebubble

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.FrameLayout
import android.widget.TextView
import kotlin.math.hypot
import kotlin.math.roundToInt

internal fun Context.dp(value: Int): Int = (resources.displayMetrics.density * value).roundToInt()
internal fun Context.dp(value: Float): Int = (resources.displayMetrics.density * value).roundToInt()

internal enum class BubbleState(val label: Int, val mark: Int = 0) {
    IDLE(R.string.start_recording),
    RECORDING(R.string.stop_recording),
    BUSY(R.string.transcribing, R.string.busy_mark),
    ERROR(R.string.bubble_error, R.string.error_mark),
    DONE(R.string.bubble_done, R.string.done_mark),
}

@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
internal class BubbleView(
    context: Context,
    tap: () -> Unit,
    cancel: () -> Unit,
    grab: () -> Unit,
    move: (dx: Int, dy: Int) -> Unit,
    save: () -> Unit,
) : FrameLayout(context) {
    private val label = TextView(context).apply {
        gravity = Gravity.CENTER
        setTextColor(context.getColor(R.color.text))
        maxLines = 1
        setAutoSizeTextTypeUniformWithConfiguration(7, 14, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private val disc = GradientDrawable().apply { shape = GradientDrawable.OVAL }
    private val outer = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setStroke(context.dp(1.5f), context.getColor(R.color.bg))
    }
    private val backgroundDrawable = LayerDrawable(arrayOf(outer, disc)).apply {
        val inset = context.dp(1.5f)
        setLayerInset(1, inset, inset, inset, inset)
    }
    private val density = resources.displayMetrics.density
    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = context.getColor(R.color.gold) }
    private val levels = FloatArray(5)
    private var oldest = 0
    private var shownSeconds = -1L
    private var state: BubbleState? = null
    private var startX = 0f
    private var startY = 0f
    private var dragging = false
    private var held = false
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private val hold = Runnable { context.app.safe("Bubble hold") { held = performLongClick() } }

    init {
        addView(label, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        background = backgroundDrawable
        foregroundGravity = Gravity.CENTER
        elevation = context.dp(4).toFloat()
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        isFocusable = true
        setOnClickListener { context.app.safe("Bubble tap", tap) }
        setOnLongClickListener {
            if (state != BubbleState.RECORDING) false else {
                context.app.safe("Cancel recording", cancel)
                true
            }
        }
        setOnTouchListener { _, event ->
            context.app.safe("Bubble touch") {
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        startX = event.rawX
                        startY = event.rawY
                        dragging = false
                        held = false
                        if (isLongClickable) postDelayed(hold, ViewConfiguration.getLongPressTimeout().toLong())
                    }
                    MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP -> if (!held) {
                        val dx = event.rawX - startX
                        val dy = event.rawY - startY
                        if (dragging || hypot(dx, dy) > slop) {
                            if (!dragging) grab()
                            dragging = true
                            removeCallbacks(hold)
                            move(dx.roundToInt(), dy.roundToInt())
                        }
                        if (event.actionMasked == MotionEvent.ACTION_UP) {
                            removeCallbacks(hold)
                            if (dragging) save() else performClick()
                        }
                    }
                    MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL -> {
                        removeCallbacks(hold)
                        held = true
                        if (dragging) save()
                        dragging = false
                    }
                }
            }
            true
        }
        render(BubbleState.IDLE)
    }

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        if (state == BubbleState.RECORDING) {
            info.addAction(AccessibilityNodeInfo.AccessibilityAction(AccessibilityNodeInfo.ACTION_LONG_CLICK, context.getString(R.string.cancel_recording)))
        }
    }

    override fun onDetachedFromWindow() = context.app.safe("Detach bubble view") {
        removeCallbacks(hold)
        super.onDetachedFromWindow()
    }

    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        if (state != BubbleState.RECORDING) return
        val radius = 1.5f * density
        val y = height / 2f + 9 * density
        for (i in levels.indices) {
            val x = width / 2f + (i - 2) * 5.5f * density
            val halfHeight = radius + levels[(oldest + i) % levels.size] * 4.5f * density
            canvas.drawRoundRect(x - radius, y - halfHeight, x + radius, y + halfHeight, radius, radius, barPaint)
        }
    }

    fun render(state: BubbleState, seconds: Long = 0, level: Float = -1f) {
        if (state != this.state) {
            this.state = state
            shownSeconds = -1L
            if (state == BubbleState.RECORDING) {
                levels.fill(0f)
                label.setPadding(context.dp(8), context.dp(10), context.dp(8), context.dp(26))
            } else {
                label.setPadding(0, 0, 0, 0)
            }
            disc.setColor(context.getColor(when (state) {
                BubbleState.IDLE, BubbleState.DONE -> R.color.line2
                BubbleState.RECORDING, BubbleState.BUSY -> R.color.raise
                BubbleState.ERROR -> R.color.red
            }))
            val active = state == BubbleState.RECORDING || state == BubbleState.BUSY
            disc.setStroke(context.dp(if (active) 3 else 1), context.getColor(if (active) R.color.gold else R.color.ink2))
            foreground = if (state == BubbleState.IDLE) context.getDrawable(R.drawable.ic_mic)?.apply { setTint(context.getColor(R.color.text)) } else null
            contentDescription = context.getString(state.label)
            isClickable = state == BubbleState.IDLE || state == BubbleState.RECORDING || state == BubbleState.ERROR
            isLongClickable = state == BubbleState.RECORDING
            label.setTextColor(context.getColor(if (state == BubbleState.ERROR) R.color.bg else R.color.text))
        }
        if (level >= 0f) {
            levels[oldest] = level
            oldest = (oldest + 1) % levels.size
            invalidate()
        }
        if (seconds == shownSeconds) return
        shownSeconds = seconds
        label.text = when (state) {
            BubbleState.RECORDING -> context.getString(R.string.elapsed, seconds / 60, seconds % 60)
            BubbleState.IDLE -> null
            else -> context.getString(state.mark)
        }
    }
}

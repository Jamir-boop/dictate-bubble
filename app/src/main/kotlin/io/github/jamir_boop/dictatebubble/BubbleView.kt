package io.github.jamir_boop.dictatebubble

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.widget.FrameLayout
import android.widget.TextView
import kotlin.math.hypot
import kotlin.math.roundToInt

internal fun Context.dp(value: Int): Int = (resources.displayMetrics.density * value).roundToInt()

internal enum class BubbleState(val color: Int, val label: Int, val mark: String = "") {
    IDLE(R.color.bubble_idle, R.string.start_recording),
    RECORDING(R.color.bubble_red, R.string.stop_recording),
    BUSY(R.color.bubble_amber, R.string.transcribing, "…"),
    ERROR(R.color.bubble_red, R.string.bubble_error, "!"),
    DONE(R.color.bubble_green, R.string.bubble_done, "✓"),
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
        setTextColor(Color.WHITE)
        setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 14f)
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private val disc = GradientDrawable().apply { shape = GradientDrawable.OVAL }
    private var state: BubbleState? = null
    private var startX = 0f
    private var startY = 0f
    private var dragging = false
    private var held = false
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private val hold = Runnable { context.app.safe("Bubble hold") { held = performLongClick() } }

    init {
        addView(label, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        background = disc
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

    override fun onDetachedFromWindow() = context.app.safe("Detach bubble view") {
        removeCallbacks(hold)
        super.onDetachedFromWindow()
    }

    fun render(state: BubbleState, seconds: Long = 0) {
        if (state != this.state) {
            this.state = state
            disc.setColor(context.getColor(state.color))
            foreground = if (state == BubbleState.IDLE) context.getDrawable(R.drawable.ic_mic) else null
            contentDescription = context.getString(state.label)
            isClickable = state == BubbleState.IDLE || state == BubbleState.RECORDING || state == BubbleState.ERROR
            isLongClickable = state == BubbleState.RECORDING
        }
        label.text = if (state == BubbleState.RECORDING) context.getString(R.string.elapsed, seconds) else state.mark
    }
}

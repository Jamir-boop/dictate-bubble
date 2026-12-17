package io.github.jamir_boop.dictatebubble

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.InputMethod
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.os.Bundle
import android.os.PowerManager
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.WindowInsets
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import java.util.UUID
import kotlin.math.roundToInt

class BubbleService : AccessibilityService() {
    private val wm get() = getSystemService(WindowManager::class.java)
    private var view: BubbleView? = null
    private var params: WindowManager.LayoutParams? = null
    private var session: Item? = null
    private var recorder: Recorder? = null
    private var foreground = false
    private var receiverRegistered = false
    private var screenOn = true
    private var connected = false
    private var flash: BubbleState? = null
    private var wasBusy = false
    private var dragX = 0
    private var dragY = 0
    internal val recording get() = session != null

    private val refresh = Runnable { app.safe("Refresh bubble") { updateVisibility() } }
    private val clearFlash = Runnable { app.safe("Clear bubble state") { flash = null; updateVisibility() } }
    private val tick = object : Runnable {
        override fun run() = app.safe("Recording timer") {
            val active = recorder ?: return@safe
            view?.render(BubbleState.RECORDING, active.elapsedMs() / 1_000, active.level())
            app.main.postDelayed(this, if (ValueAnimator.areAnimatorsEnabled()) 100 else 1_000)
        }
    }
    private val stateChanged: () -> Unit = {
        val busy = app.dictation.busy
        if (wasBusy && !busy) {
            if (app.dictation.lastResult == Status.DONE) flash(BubbleState.DONE, 650) else flash(BubbleState.ERROR, 4_000)
        }
        wasBusy = busy
        updateVisibility()
    }
    private val screenEvents = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = app.safe("Screen event") {
            screenOn = intent.action != Intent.ACTION_SCREEN_OFF
            updateVisibility()
            if (screenOn) queueRefresh()
        }
    }

    override fun onServiceConnected() = app.safe("Connect accessibility service") {
        app.diagnostics.execute { app.log("Bubble service connected") }
        connected = true
        screenOn = getSystemService(PowerManager::class.java).isInteractive
        app.bubble = this
        app.prefs.store.edit().putBoolean("wantService", true).apply()
        if (!receiverRegistered) {
            registerReceiver(screenEvents, IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_SCREEN_ON)
            }, Context.RECEIVER_NOT_EXPORTED)
            receiverRegistered = true
        }
        app.onChanged.add(stateChanged)
        app.notifications.clearServiceOff()
        app.changed()
        queueRefresh()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = app.safe("Accessibility event") { queueRefresh() }

    override fun onInterrupt() = app.safe("Interrupt accessibility service") { queueRefresh() }

    override fun onConfigurationChanged(newConfig: Configuration) = app.safe("Bubble configuration") {
        super.onConfigurationChanged(newConfig)
        hide()
        queueRefresh()
    }

    override fun onUnbind(intent: Intent?): Boolean {
        app.safe("Unbind accessibility service") {
            app.prefs.store.edit().putBoolean("wantService", false).apply()
        }
        app.safe("Disconnect accessibility service") { disconnect() }
        return false
    }

    override fun onDestroy() = app.safe("Destroy accessibility service") {
        try {
            disconnect()
        } finally {
            super.onDestroy()
        }
    }

    private fun disconnect() {
        connected = false
        if (app.bubble === this) app.bubble = null
        app.onChanged.remove(stateChanged)
        app.main.removeCallbacks(refresh)
        app.main.removeCallbacks(clearFlash)
        app.safe("Finish disconnected recording") { finishRecording(upload = false) }
        app.safe("Remove bubble") { hide() }
        if (receiverRegistered) {
            receiverRegistered = false
            app.safe("Unregister screen receiver") { unregisterReceiver(screenEvents) }
        }
        app.changed()
    }

    private fun queueRefresh() {
        if (connected && !app.main.hasCallbacks(refresh)) app.main.postDelayed(refresh, 50)
    }

    private fun keyboardShown() = windows.any { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }

    private fun screenInteractive() = screenOn && getSystemService(PowerManager::class.java).isInteractive

    private fun updateVisibility() {
        if (!connected || !screenInteractive() || !(recording || app.dictation.busy || keyboardShown())) {
            hide()
            return
        }
        if (view == null) show()
        val state = when {
            recording -> BubbleState.RECORDING
            app.dictation.busy -> BubbleState.BUSY
            else -> flash ?: BubbleState.IDLE
        }
        view?.render(state, (recorder?.elapsedMs() ?: 0) / 1_000)
    }

    @SuppressLint("RtlHardcoded")
    private fun show() {
        val size = dp(56)
        val window = WindowManager.LayoutParams(size, size, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.TOP or Gravity.LEFT
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING
            setFitInsetsTypes(safeInsets)
        }
        val (width, height) = screenSize()
        val prefs = app.prefs.store
        window.x = clampPosition((width * prefs.getFloat("bubbleX", .86f)).roundToInt(), width, size)
        window.y = clampPosition((height * prefs.getFloat("bubbleY", .48f)).roundToInt(), height, size)
        val bubble = BubbleView(this, tap = ::tap, cancel = { finishRecording(cancel = true) },
            grab = { dragX = window.x; dragY = window.y },
            move = { x, y ->
                val (w, h) = screenSize()
                window.x = clampPosition(dragX + x, w, size)
                window.y = clampPosition(dragY + y, h, size)
                view?.let { wm.updateViewLayout(it, window) }
            }, save = ::savePosition)
        wm.addView(bubble, window)
        params = window
        view = bubble
    }

    private fun hide() {
        val old = view ?: return
        view = null
        params = null
        wm.removeViewImmediate(old)
    }

    private fun screenSize(): Pair<Int, Int> {
        val metrics = wm.currentWindowMetrics
        val insets = metrics.windowInsets.getInsetsIgnoringVisibility(safeInsets)
        return (metrics.bounds.width() - insets.left - insets.right).coerceAtLeast(0) to
            (metrics.bounds.height() - insets.top - insets.bottom).coerceAtLeast(0)
    }

    private fun savePosition() {
        val window = params ?: return
        val (w, h) = screenSize()
        app.prefs.store.edit().putFloat("bubbleX", window.x.toFloat() / w.coerceAtLeast(1))
            .putFloat("bubbleY", window.y.toFloat() / h.coerceAtLeast(1)).apply()
    }

    private fun tap() {
        when {
            recording -> finishRecording()
            // An error flash must not block the next dictation; the short done flash absorbs a double tap.
            !app.dictation.busy && flash != BubbleState.DONE -> startRecording()
        }
    }

    private fun startRecording() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            recordingFailed(getString(R.string.missing_mic))
            return
        }
        val id = UUID.randomUUID().toString()
        val item = Item(id, System.currentTimeMillis(), "audio/$id.ogg", 0, status = Status.RECORDING)
        try {
            startForeground(RECORDING_NOTIFICATION_ID, app.notifications.recording(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            foreground = true
            session = item
            app.changed()
            app.dictation.reserve(item) { error ->
                if (session?.id == id) {
                    if (error != null) {
                        finishRecording(error = error)
                    } else {
                        try {
                            recorder = Recorder(app, app.dictation.audio(item), onLimit = {
                                if (session?.id == id) finishRecording(atLimit = true)
                            }, onError = {
                                if (session?.id == id) finishRecording(error = it)
                            })
                            view?.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                            tick.run()
                        } catch (e: Exception) {
                            app.log("Start recorder", e)
                            finishRecording(error = publicError(e))
                        }
                    }
                }
            }
        } catch (e: Exception) {
            app.log("Start foreground recording", e)
            if (session != null) finishRecording(error = publicError(e)) else recordingFailed(publicError(e))
        }
    }

    private fun finishRecording(cancel: Boolean = false, upload: Boolean = true, atLimit: Boolean = false, error: String? = null) {
        val item = session ?: return
        session = null
        val active = recorder
        recorder = null
        val duration = active?.elapsedMs() ?: 0
        var failure = error
        app.main.removeCallbacks(tick)
        try {
            active?.stop()
        } catch (e: Exception) {
            if (duration >= 500 && !cancel && !atLimit) failure = failure ?: publicError(e)
            app.log("Stop recorder", e)
        } finally {
            if (foreground) {
                foreground = false
                app.safe("Stop foreground recording") { stopForeground(STOP_FOREGROUND_REMOVE) }
            }
        }
        if (active != null) app.safe("Recording haptic") { view?.performHapticFeedback(HapticFeedbackConstants.CONFIRM) }
        val saved = item.copy(durationMs = duration, status = Status.RECORDED)
        when {
            cancel || duration < 500 -> app.dictation.discard(item)
            failure != null -> app.dictation.preserve(saved.copy(status = Status.FAILED, error = failure))
            upload -> app.dictation.transcribe(saved)
            else -> app.dictation.preserve(saved.copy(status = Status.FAILED, error = getString(R.string.recording_interrupted)))
        }
        if (failure != null) recordingFailed(failure)
        app.changed()
    }

    private fun publicError(e: Throwable) = redact(exceptionError(e), app.prefs.config().keys)

    private fun recordingFailed(reason: String) {
        app.log(reason, failure = true)
        app.safe("Recording failure notification") { app.notifications.recordingFailed(reason) }
        flash(BubbleState.ERROR, 4_000)
    }

    private fun flash(state: BubbleState, duration: Long) {
        flash = state
        app.main.removeCallbacks(clearFlash)
        app.main.postDelayed(clearFlash, duration)
        updateVisibility()
    }

    internal fun insert(text: String, retry: Boolean): String {
        try {
            val editor = inputMethod
            val focus = findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            val targetPackage = focus?.packageName?.toString() ?: editor?.currentInputEditorInfo?.packageName
            if (!retry || (screenInteractive() && keyboardShown() && targetPackage != null && targetPackage != packageName)) {
                val connection = editor?.currentInputConnection
                var committed = false
                if (connection != null) {
                    try {
                        val inserted = withLeadingSpace(text, textBeforeCursor(connection, 1)?.lastOrNull()?.toString())
                        connection.commitText(inserted, 1, null)
                        committed = true
                        if (committedTextArrived(textBeforeCursor(connection, CONFIRM_TAIL + 1), inserted)) {
                            return getString(R.string.inserted_connection)
                        }
                        app.log("Insert not confirmed")
                    } catch (e: Exception) {
                        app.log("Insert with input connection", e)
                    }
                }
                // After a commit, setting the node text could double the text if the commit arrives late.
                if (!committed && focus?.isEditable == true && setNodeText(focus, text)) return getString(R.string.inserted_node)
            }
        } catch (e: Exception) {
            app.log("Insert with accessibility", e)
        }
        app.copy(text)
        return getString(R.string.copied_note)
    }

    // The accessibility connection exposes surrounding text, not getTextBeforeCursor.
    private fun textBeforeCursor(connection: InputMethod.AccessibilityInputConnection, length: Int): CharSequence? = try {
        connection.getSurroundingText(length, 0, 0)?.let {
            it.text.subSequence(0, minOf(it.selectionStart, it.selectionEnd).coerceIn(0, it.text.length))
        }
    } catch (e: Exception) {
        app.log("Read before cursor", e)
        null
    }

    private fun setNodeText(node: AccessibilityNodeInfo, text: String): Boolean {
        val existing = if (node.isShowingHintText) "" else node.text?.toString().orEmpty()
        val start = if (node.textSelectionStart < 0 || node.textSelectionEnd < 0) existing.length else
            minOf(node.textSelectionStart, node.textSelectionEnd, existing.length)
        val end = if (node.textSelectionStart < 0 || node.textSelectionEnd < 0) start else
            minOf(maxOf(node.textSelectionStart, node.textSelectionEnd), existing.length)
        val inserted = withLeadingSpace(text, existing.getOrNull(start - 1)?.toString())
        val updated = existing.replaceRange(start, end, inserted)
        if (!node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, updated)
            })) return false
        app.safe("Move cursor after insertion") {
            val cursor = start + inserted.length
            node.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, Bundle().apply {
                putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, cursor)
                putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, cursor)
            })
        }
        return true
    }

    private companion object {
        val safeInsets = WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()
    }
}

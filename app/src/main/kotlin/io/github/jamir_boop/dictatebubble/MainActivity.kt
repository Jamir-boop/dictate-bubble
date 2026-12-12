package io.github.jamir_boop.dictatebubble

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.text.InputType
import android.view.View
import android.view.WindowInsets
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import java.text.DateFormat
import java.util.Date

class MainActivity : Activity() {
    private lateinit var body: LinearLayout
    private lateinit var serviceStatus: TextView
    private lateinit var micStatus: TextView
    private lateinit var notificationStatus: TextView
    private lateinit var batteryStatus: TextView
    private lateinit var selfHealStatus: TextView
    private lateinit var micButton: Button
    private lateinit var notificationButton: Button
    private lateinit var batteryButton: Button
    private lateinit var crash: TextView
    private lateinit var rows: LinearLayout
    private var displayedItems: List<Item>? = null
    private var displayedBusy: Boolean? = null
    private val changed: () -> Unit = { refreshStatus(); refreshHistory(); refreshCrash() }

    override fun onCreate(savedInstanceState: Bundle?) = app.safe("Create settings activity") {
        super.onCreate(savedInstanceState)
        body = column().apply { setPadding(dp(20), dp(8), dp(20), dp(24)) }
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            addView(body)
            setOnApplyWindowInsetsListener { view, insets ->
                app.safe("Apply settings insets") {
                    val padding = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime())
                    view.setPadding(padding.left, padding.top, padding.right, padding.bottom)
                }
                WindowInsets.CONSUMED
            }
        }
        setContentView(scroll)
        body.isFocusableInTouchMode = true
        body.requestFocus()
        heading(R.string.app_name, 28)
        buildStatus()
        heading(R.string.last_crash)
        crash = text(body).apply { setTextIsSelectable(true) }
        button(body, R.string.clear) { app.clearLog(); refreshCrash() }
        buildSettings()
        heading(R.string.history)
        rows = column().also { body.addView(it) }
    }

    override fun onResume() = app.safe("Resume settings activity") {
        super.onResume()
        app.onChanged.add(changed)
        displayedItems = null
        changed()
        Watchdog.checkLater(app)
    }

    override fun onPause() = app.safe("Pause settings activity") {
        app.onChanged.remove(changed)
        super.onPause()
    }

    @Deprecated("Legacy permission callback for platform Activity")
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) =
        app.safe("Settings permission result") {
            super.onRequestPermissionsResult(requestCode, permissions, grantResults)
            refreshStatus()
        }

    private fun buildStatus() {
        heading(R.string.status)
        text(body).setText(R.string.autostart_required)
        button(body, R.string.autostart) {
            try {
                startActivity(Intent().setComponent(ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity")))
            } catch (_: ActivityNotFoundException) {
                showAppDetails()
            } catch (_: SecurityException) {
                showAppDetails()
            }
        }
        batteryStatus = text(body)
        batteryButton = button(body, R.string.unrestrict_battery) {
            startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, packageUri()))
        }
        serviceStatus = text(body)
        button(body, R.string.open_accessibility) { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        micStatus = text(body)
        micButton = button(body, R.string.grant_mic) { requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1) }
        notificationStatus = text(body)
        notificationButton = button(body, R.string.grant_notifications) { requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 2) }
        selfHealStatus = text(body)
        text(body).apply { setText(R.string.grant_command); setTextIsSelectable(true) }
    }

    private fun buildSettings() {
        heading(R.string.settings)
        val config = app.prefs.config()
        heading(R.string.transcription, 16)
        val urlInput = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        val passwordInput = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        val base = field(R.string.base_urls, config.transcription.base,
            urlInput or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS)
        val model = field(R.string.model, config.transcription.model)
        val key = field(R.string.api_key, config.transcription.key, passwordInput)
        val language = field(R.string.language, config.language)
        heading(R.string.fallback, 16)
        val fallbackBase = field(R.string.base_url, config.fallback.base, urlInput)
        val fallbackModel = field(R.string.model, config.fallback.model)
        val fallbackKey = field(R.string.api_key, config.fallback.key, passwordInput)
        val cleanupEnabled = Switch(this).apply {
            setText(R.string.cleanup)
            isChecked = config.cleanupEnabled
            minHeight = dp(48)
            body.addView(this)
        }
        val cleanupBase = field(R.string.base_url, config.cleanup.base, urlInput)
        val cleanupModel = field(R.string.model, config.cleanup.model)
        val cleanupKey = field(R.string.api_key, config.cleanup.key, passwordInput)
        val prompt = field(R.string.prompt, config.prompt, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE)
        button(body, R.string.save) {
            app.prefs.save(Config(Provider(base.text.toString(), model.value(), key.value()),
                Provider(fallbackBase.value(), fallbackModel.value(), fallbackKey.value()), language.value(),
                cleanupEnabled.isChecked, Provider(cleanupBase.value(), cleanupModel.value(), cleanupKey.value()), prompt.value()))
            Toast.makeText(this, R.string.settings_saved, Toast.LENGTH_SHORT).show()
        }
    }

    private fun refreshStatus() {
        serviceStatus.setText(when {
            Watchdog.running(this) -> R.string.service_running
            Watchdog.enabled(this) -> R.string.service_not_running
            else -> R.string.service_off
        })
        val microphone = granted(Manifest.permission.RECORD_AUDIO)
        val notifications = granted(Manifest.permission.POST_NOTIFICATIONS)
        val unrestricted = getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)
        micStatus.text = getString(R.string.mic_status, permissionLabel(microphone))
        notificationStatus.text = getString(R.string.notification_status, permissionLabel(notifications))
        batteryStatus.text = getString(R.string.battery_status, getString(if (unrestricted) R.string.battery_unrestricted else R.string.battery_restricted))
        selfHealStatus.text = getString(R.string.self_heal_status, permissionLabel(Watchdog.canHeal(this)))
        micButton.visibility = if (microphone) View.GONE else View.VISIBLE
        notificationButton.visibility = if (notifications) View.GONE else View.VISIBLE
        batteryButton.visibility = if (unrestricted) View.GONE else View.VISIBLE
    }

    private fun refreshCrash() {
        val log = app.crashText()
        crash.text = log.ifEmpty { getString(R.string.no_crash) }
    }

    private fun refreshHistory() {
        val dictation = app.dictation
        val busy = dictation.busy || app.bubble?.recording == true
        val items = dictation.items
        if (displayedItems === items && displayedBusy == busy) return
        displayedItems = items
        displayedBusy = busy
        rows.removeAllViews()
        if (items.isEmpty()) text(rows).setText(R.string.history_empty)
        val formatter = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
        for (item in items) {
            val summary = text(rows, 14)
            summary.setPadding(0, dp(10), 0, 0)
            summary.text = getString(R.string.history_item, formatter.format(Date(item.createdAt)), item.durationMs / 1_000.0, item.status.name)
            val details = listOf(item.text, item.error, item.note).filter { it.isNotEmpty() }.joinToString("\n")
            if (details.isNotEmpty()) text(rows).apply { text = details; setTextIsSelectable(true) }
            val actions = LinearLayout(this).also { rows.addView(it) }
            button(actions, R.string.copy) { app.copy(item.text) }.isEnabled = item.text.isNotEmpty()
            button(actions, R.string.retry) { dictation.retry(item.id) }.isEnabled = dictation.canRetry(item)
        }
    }

    private fun permissionLabel(granted: Boolean) = getString(if (granted) R.string.permission_granted else R.string.permission_not_granted)
    private fun granted(permission: String) = checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
    private fun packageUri() = Uri.fromParts("package", packageName, null)
    private fun showAppDetails() = startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri()))
    private fun EditText.value() = text.toString().trim()
    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

    private fun heading(title: Int, size: Int = 20) {
        text(body, size).apply {
            setText(title)
            setPadding(0, dp(16), 0, dp(6))
            isAccessibilityHeading = true
        }
    }

    private fun text(parent: LinearLayout, size: Int = 16) = TextView(this).apply {
        textSize = size.toFloat()
        parent.addView(this)
    }

    private fun button(parent: LinearLayout, title: Int, action: () -> Unit) = Button(this).apply {
        setText(title)
        setOnClickListener { app.safe("Settings button", action) }
        parent.addView(this)
    }

    private fun field(title: Int, value: String, type: Int = InputType.TYPE_CLASS_TEXT): EditText {
        val edit = EditText(this).apply {
            id = View.generateViewId()
            isSaveEnabled = false
            if (type and InputType.TYPE_TEXT_FLAG_MULTI_LINE == 0) setSingleLine(true)
            inputType = type
            if (type and InputType.TYPE_MASK_VARIATION == InputType.TYPE_TEXT_VARIATION_PASSWORD) {
                importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
            }
            setText(value)
        }
        text(body, 14).apply { setText(title); labelFor = edit.id }
        body.addView(edit)
        return edit
    }
}

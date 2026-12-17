package io.github.jamir_boop.dictatebubble

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.window.OnBackInvokedCallback

class MainActivity : Activity() {
    private enum class Screen { HOME, HISTORY, SETTINGS, DETAILS }
    private data class Health(val enabled: Boolean, val running: Boolean, val microphone: Boolean,
        val notifications: Boolean, val battery: Boolean, val selfHeal: Boolean, val autostart: Boolean)

    private var screen = Screen.HOME
    private lateinit var root: LinearLayout
    private lateinit var home: LinearLayout
    private lateinit var homeStatus: LinearLayout
    private lateinit var homeRows: LinearLayout
    private lateinit var emptyHome: TextView
    private lateinit var allDictations: View
    private var historyAdapter: HistoryAdapter? = null
    private var attentionOnly = false
    private var settingsForm: ((Config) -> Config)? = null
    private var settingsExpanded = false
    private var setupContainer: LinearLayout? = null
    private var watchdogAwaiting = false
    private var settingsScroll = 0
    private var healthRequest = 0
    private val backCallback = OnBackInvokedCallback { navigateBack() }
    private val changed: () -> Unit = {
        when (screen) {
            Screen.HOME -> refreshHome()
            Screen.HISTORY -> historyAdapter?.notifyDataSetChanged()
            Screen.SETTINGS -> refreshHealth()
            Screen.DETAILS -> Unit
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) = app.safe("Create activity") {
        super.onCreate(savedInstanceState)
        window.setDecorFitsSystemWindows(false)
        root = column(this)
        root.setOnApplyWindowInsetsListener { view, insets ->
            val padding = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime())
            view.setPadding(dp(16) + padding.left, padding.top, dp(16) + padding.right, dp(16) + padding.bottom)
            WindowInsets.CONSUMED
        }
        setContentView(root)
        onBackInvokedDispatcher.registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, backCallback)
        buildHome()
    }

    override fun onResume() = app.safe("Resume activity") {
        super.onResume()
        app.onChanged.add(changed)
        watchdogAwaiting = true
        changed()
        // Watchdog publishes app.changed() after this callback.
        Watchdog.checkLater(app) { watchdogAwaiting = false }
    }

    override fun onPause() = app.safe("Pause activity") {
        saveSettings()
        app.onChanged.remove(changed)
        super.onPause()
    }

    override fun onDestroy() = app.safe("Destroy activity") {
        onBackInvokedDispatcher.unregisterOnBackInvokedCallback(backCallback)
        super.onDestroy()
    }

    @Deprecated("Legacy permission callback for platform Activity")
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) = app.safe("Permission result") {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        changed()
    }

    private fun buildHome() {
        home = column(this)
        root.addView(home, matchWidth(1f))
        home.addView(topBar(getString(R.string.app_name)) {
            it.addView(icon(this, R.drawable.ic_settings, getString(R.string.settings)) { showSettings() })
        })
        val body = scrolling(home)
        homeStatus = column(this).also { body.addView(it) }
        body.addView(sectionTitle(this, R.string.recent))
        homeRows = column(this).also { body.addView(it) }
        emptyHome = text(this, color = R.color.ink2).apply { setText(R.string.history_empty) }
        body.addView(emptyHome)
        allDictations = rowButton(this, getString(R.string.all_dictations), chevron = true) { showHistory() }
        body.addView(allDictations)
    }

    private fun showHome() {
        screen = Screen.HOME
        historyAdapter = null
        settingsForm = null
        setupContainer = null
        root.removeAllViews()
        root.addView(home, matchWidth(1f))
        refreshHome()
    }

    private fun refreshHome() {
        val items = app.dictation.items
        refreshHealth()
        val count = minOf(items.size, 3)
        while (homeRows.childCount > count) homeRows.removeViewAt(count)
        for (index in 0 until count) {
            val row = homeRows.getChildAt(index) as? DictationRow ?: DictationRow(this).also { homeRows.addView(it) }
            row.bind(items[index])
        }
        emptyHome.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
        allDictations.visibility = if (items.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun bindHomeStatus(health: Health, preview: Boolean) {
        val parent = homeStatus
        parent.removeAllViews()
        if (preview) {
            readyStatus(parent)
        } else if (!health.enabled) {
            parent.addView(statusBand(R.string.service_off_title, R.string.service_off_detail, R.string.turn_on, failure = true) {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            })
        } else if (!health.running) {
            val restarting = health.selfHeal && watchdogAwaiting
            parent.addView(statusBand(R.string.service_stopped_title,
                if (restarting) R.string.service_restarting_detail else R.string.service_stopped_detail,
                if (restarting) null else if (health.selfHeal) R.string.turn_on else R.string.open_autostart, failure = true) {
                if (health.selfHeal) startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) else openAutostart()
            })
        } else if (!health.microphone) {
            parent.addView(statusBand(R.string.microphone_off_title, R.string.microphone_off_detail, R.string.allow_microphone, failure = true) {
                requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1)
            })
        } else if (!health.notifications) {
            parent.addView(statusBand(R.string.notifications_off_title, R.string.notifications_off_detail, R.string.allow_notifications) {
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 2)
            })
        } else if (!health.battery) {
            parent.addView(statusBand(R.string.battery_limited_title, R.string.battery_limited_detail, R.string.remove_limits) {
                requestBatteryExemption()
            })
        } else readyStatus(parent)
        val now = System.currentTimeMillis()
        val pending = app.dictation.items.count { app.dictation.willRetry(it, now) }
        if (pending > 0) parent.addView(text(this, 14f, R.color.gold).apply {
            text = resources.getQuantityString(R.plurals.pending_retries, pending, pending)
            setPadding(0, dp(12), 0, 0)
        })
    }

    private fun readyStatus(parent: LinearLayout) {
        parent.addView(text(this, 14f, R.color.ink2).apply {
            text = getString(R.string.row_detail, getString(R.string.state_done_symbol, getString(R.string.status_ready)),
                getString(R.string.status_ready_detail))
        })
    }

    private fun showHistory() {
        screen = Screen.HISTORY
        attentionOnly = false
        root.removeAllViews()
        root.addView(topBar(getString(R.string.history), back = true))
        val body = column(this)
        root.addView(body, matchWidth(1f))
        val chips = column(this, vertical = false).apply { setPadding(0, 0, 0, dp(12)) }
        chips.addView(actionButton(this, R.string.filter_all) { attentionOnly = false; historyAdapter?.notifyDataSetChanged() })
        chips.addView(actionButton(this, R.string.filter_attention) { attentionOnly = true; historyAdapter?.notifyDataSetChanged() },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(8) })
        body.addView(chips)
        val empty = text(this, color = R.color.ink2).apply { gravity = Gravity.CENTER }
        val list = ListView(this)
        list.divider = getDrawable(R.drawable.row_divider)
        list.dividerHeight = 1
        body.addView(empty, matchWidth(1f))
        list.emptyView = empty
        historyAdapter = HistoryAdapter(empty, chips)
        list.adapter = historyAdapter
        historyAdapter?.notifyDataSetChanged()
        body.addView(list, matchWidth(1f))
    }

    private fun updateChips(chips: LinearLayout) {
        for (i in 0 until chips.childCount) chips.getChildAt(i).let { chip ->
            val selected = (i == 0) != attentionOnly
            chip.isSelected = selected
            chip.background = panel(this, if (selected) R.color.border else R.color.bg, R.color.line2).apply { cornerRadius = dp(5).toFloat() }
            (chip as Button).setTextColor(getColor(if (selected) R.color.text else R.color.ink2))
        }
    }

    private inner class HistoryAdapter(val empty: TextView, val chips: LinearLayout) : BaseAdapter() {
        private var rows: List<Item> = emptyList()
        override fun getCount() = rows.size
        override fun getItem(position: Int) = rows[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getView(position: Int, convertView: View?, parent: ViewGroup?) =
            (convertView as? DictationRow ?: DictationRow(this@MainActivity)).apply { bind(getItem(position)) }
        override fun notifyDataSetChanged() {
            rows = if (attentionOnly) app.dictation.items.filter(::needsAttention) else app.dictation.items
            empty.setText(if (attentionOnly) R.string.history_attention_empty else R.string.history_empty)
            super.notifyDataSetChanged()
            updateChips(chips)
        }
    }

    private fun showSettings() {
        val detailsReturn = screen == Screen.DETAILS
        screen = Screen.SETTINGS
        if (!detailsReturn) settingsExpanded = false
        root.removeAllViews()
        root.addView(topBar(getString(R.string.settings), back = true) {
            it.addView(text(this, 12f, R.color.ink2).apply {
                setText(R.string.saves_automatically)
                gravity = Gravity.END
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        })
        val body = scrolling()
        val config = app.prefs.config()
        val uri = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        val password = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        body.addView(sectionTitle(this, R.string.section_server))
        val base = labeledField(body, R.string.base_urls, config.transcription.base, R.string.base_urls_helper,
            uri or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS)
        val model = labeledField(body, R.string.model, config.transcription.model)
        val key = labeledField(body, R.string.api_key, config.transcription.key, type = password)
        val language = labeledField(body, R.string.language, config.language, R.string.language_helper)
        body.addView(sectionTitle(this, R.string.section_cleanup))
        val cleanupEnabled = Switch(this).apply {
            setText(R.string.cleanup)
            setTextColor(getColor(R.color.text))
            minHeight = dp(48)
            thumbTintList = ColorStateList.valueOf(getColor(R.color.line2))
            isChecked = config.cleanupEnabled
            trackTintList = ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                intArrayOf(getColor(R.color.text), getColor(R.color.ink2)))
        }
        body.addView(cleanupEnabled)
        val cleanupFields = column(this).also { body.addView(it) }
        val cleanupBase = labeledField(cleanupFields, R.string.base_url, config.cleanup.base, type = uri)
        val cleanupModel = labeledField(cleanupFields, R.string.model, config.cleanup.model)
        val cleanupKey = labeledField(cleanupFields, R.string.api_key, config.cleanup.key, type = password)
        val prompt = labeledField(cleanupFields, R.string.prompt, config.prompt, type = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE)
        cleanupFields.visibility = if (cleanupEnabled.isChecked) View.VISIBLE else View.GONE
        cleanupEnabled.setOnCheckedChangeListener { _, checked -> cleanupFields.visibility = if (checked) View.VISIBLE else View.GONE }
        body.addView(sectionTitle(this, R.string.section_phone_setup))
        setupContainer = column(this)
        body.addView(setupContainer)
        refreshHealth()
        body.addView(sectionTitle(this, R.string.section_diagnostics))
        refreshLogSummary(body)
        settingsForm = { stored ->
            configFromForm(stored, Provider(base.value(), model.value(), key.value()), language.value(),
                cleanupEnabled.isChecked, Provider(cleanupBase.value(), cleanupModel.value(), cleanupKey.value()), prompt.value())
        }
        if (detailsReturn) body.post { (body.parent as? ScrollView)?.scrollY = settingsScroll }
    }

    private fun refreshHealth() {
        val request = ++healthRequest
        val homeVisible = screen == Screen.HOME
        app.diagnostics.execute {
            app.safe("Check phone setup") {
                val health = health()
                val preview = homeVisible && Preview.forceReady(this)
                app.main.post {
                    if (request == healthRequest && !isDestroyed) {
                        if (screen == Screen.HOME) bindHomeStatus(health, preview)
                        if (screen == Screen.SETTINGS) refreshPhoneSetup(health)
                    }
                }
            }
        }
    }

    private fun refreshPhoneSetup(health: Health) {
        val container = setupContainer ?: return
        container.removeAllViews()
        val serviceOn = health.running && health.enabled
        val count = listOf(serviceOn, health.microphone, health.notifications, health.battery,
            health.autostart, health.selfHeal).count { !it }
        val summary = if (count == 0) getString(R.string.all_good) else resources.getQuantityString(R.plurals.needs_attention, count, count)
        val summaryText = getString(if (count == 0) R.string.state_done_symbol else R.string.state_progress_symbol, summary)
        val summaryRow = rowButton(this, summaryText) {
            settingsExpanded = !settingsExpanded
            refreshPhoneSetup(health)
        }.apply { setTextColor(getColor(if (count == 0) R.color.text else R.color.gold)) }
        container.addView(summaryRow)
        if (!settingsExpanded) return
        container.addView(checkRow(R.string.accessibility, if (serviceOn) R.string.running else if (health.enabled) R.string.stopped else R.string.off,
            if (!serviceOn) R.string.turn_on else null) { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) })
        container.addView(checkRow(R.string.microphone, if (health.microphone) R.string.granted else R.string.not_granted,
            if (!health.microphone) R.string.allow_microphone else null) { requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1) })
        container.addView(checkRow(R.string.notifications, if (health.notifications) R.string.granted else R.string.not_granted,
            if (!health.notifications) R.string.allow_notifications else null) { requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 2) })
        container.addView(checkRow(R.string.battery, if (health.battery) R.string.no_restrictions else R.string.restricted,
            if (!health.battery) R.string.remove_limits else null) { requestBatteryExemption() })
        container.addView(checkRow(R.string.autostart, if (health.autostart) R.string.opened else R.string.not_opened, R.string.open_settings, ::openAutostart))
        container.addView(text(this, 14f, R.color.ink2).apply { setText(R.string.autostart_required) })
        container.addView(checkRow(R.string.self_heal, if (health.selfHeal) R.string.granted else R.string.not_granted))
        if (!health.selfHeal) container.addView(text(this, 13f, R.color.ink2).apply {
            setText(R.string.grant_command)
            setTextIsSelectable(true)
            setPadding(0, dp(8), 0, 0)
        })
    }

    private fun refreshLogSummary(parent: LinearLayout) {
        val label = getString(R.string.error_log)
        val row = rowButton(this, label, chevron = true) { showDetails() }
        parent.addView(row)
        app.diagnostics.execute {
            app.safe("Count log entries") {
                val count = app.logEntryCount()
                app.main.post {
                    if (row.isAttachedToWindow) row.text = getString(R.string.row_detail, label,
                        resources.getQuantityString(R.plurals.log_entries, count, count))
                }
            }
        }
    }

    private fun showDetails() {
        saveSettings()
        settingsForm = null
        setupContainer = null
        settingsScroll = root.getChildAt(1).scrollY
        screen = Screen.DETAILS
        root.removeAllViews()
        root.addView(topBar(getString(R.string.error_log), back = true))
        val log = text(this, 13f, R.color.ink2).apply {
            typeface = Typeface.MONOSPACE
            setTextIsSelectable(true)
        }
        root.addView(ScrollView(this).apply { addView(log) }, matchWidth(1f))
        val copy = actionButton(this, R.string.copy_log, primary = true) { app.copy(log.text.toString(), showToast = false) }
        copy.isEnabled = false
        val clear = actionButton(this, R.string.clear) {
            app.diagnostics.execute {
                app.safe("Clear log") {
                    app.clearLog()
                    app.main.post {
                        log.setText(R.string.no_errors)
                        copy.isEnabled = false
                    }
                }
            }
        }
        val stack = resources.configuration.fontScale >= 1.5f
        root.addView(column(this, stack).apply {
            setPadding(0, dp(16), 0, 0)
            addView(copy, if (stack) matchWidth() else LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(clear, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                if (stack) topMargin = dp(16) else marginStart = dp(16)
                gravity = Gravity.END
            })
        })
        app.diagnostics.execute {
            app.safe("Read log") {
                val entries = app.crashText()
                app.main.post {
                    log.text = entries.ifEmpty { getString(R.string.no_errors) }
                    copy.isEnabled = entries.isNotEmpty()
                }
            }
        }
    }

    private fun topBar(title: String, back: Boolean = false, trailing: (LinearLayout) -> Unit = {}) = column(this, false).apply {
        minimumHeight = dp(72)
        gravity = Gravity.CENTER_VERTICAL
        if (back) addView(icon(this@MainActivity, R.drawable.ic_back, getString(R.string.back)) { navigateBack() })
        addView(text(this@MainActivity, 21f).apply {
            text = title
            isAccessibilityHeading = true
            typeface = Typeface.DEFAULT_BOLD
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        trailing(this)
    }

    private fun scrolling(parent: LinearLayout = root) = column(this).also {
        parent.addView(ScrollView(this).apply {
            isFillViewport = true
            addView(it, matchWidth())
        }, matchWidth(1f))
    }

    private fun statusBand(title: Int, detail: Int, button: Int?, failure: Boolean = false, onAction: () -> Unit = {}) = column(this).apply {
        background = panel(this@MainActivity, if (failure) R.color.redPanel else R.color.goldPanel, if (failure) R.color.red else R.color.gold)
        setPadding(dp(15), dp(20), dp(15), dp(16))
        addView(text(this@MainActivity, 24f, if (failure) R.color.red else R.color.gold).apply {
            text = getString(if (failure) R.string.state_failure_symbol else R.string.state_progress_symbol, getString(title))
            typeface = Typeface.DEFAULT_BOLD
        })
        addView(text(this@MainActivity, 14f).apply { setText(detail); setPadding(0, dp(8), 0, if (button == null) 0 else dp(16)) })
        if (button != null) addView(actionButton(this@MainActivity, button, true, onAction), matchWidth())
    }

    private fun checkRow(label: Int, state: Int, action: Int? = null, onAction: (() -> Unit)? = null) = column(this).apply {
        minimumHeight = dp(48)
        gravity = Gravity.CENTER_VERTICAL
        addView(text(this@MainActivity).apply { text = getString(R.string.row_detail, getString(label), getString(state)) })
        if (action != null) addView(actionButton(this@MainActivity, action, false, onAction ?: {}),
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { gravity = Gravity.END })
    }

    private fun navigateBack() {
        when (screen) {
            Screen.HOME -> finish()
            Screen.HISTORY -> showHome()
            Screen.SETTINGS -> { saveSettings(); showHome() }
            Screen.DETAILS -> showSettings()
        }
    }

    private fun saveSettings() {
        val readForm = settingsForm ?: return
        val stored = app.prefs.config()
        val updated = readForm(stored)
        if (updated != stored) app.prefs.save(updated)
    }

    private fun health() = Health(Watchdog.enabled(this), Watchdog.running(this), granted(Manifest.permission.RECORD_AUDIO),
        granted(Manifest.permission.POST_NOTIFICATIONS), getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName),
        Watchdog.canHeal(this), app.prefs.store.getBoolean("autostartOpened", false))

    private fun granted(permission: String) = checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
    private fun packageUri() = Uri.fromParts("package", packageName, null)
    private fun requestBatteryExemption() = startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, packageUri()))
    private fun showAppDetails() = startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri()))
    private fun openAutostart() {
        app.prefs.store.edit().putBoolean("autostartOpened", true).apply()
        try {
            startActivity(Intent().setComponent(ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity")))
        } catch (_: ActivityNotFoundException) {
            showAppDetails()
        } catch (_: SecurityException) {
            showAppDetails()
        }
    }

    private fun EditText.value() = text.toString()
    private fun matchWidth(weight: Float = 0f) = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
        if (weight == 0f) LinearLayout.LayoutParams.WRAP_CONTENT else 0, weight)
}

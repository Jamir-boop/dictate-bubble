package io.github.jamir_boop.dictatebubble

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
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
import java.text.DateFormat
import java.util.Date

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
            view.setPadding(padding.left, padding.top, padding.right, dp(16) + padding.bottom)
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
        val bar = topBar(getString(R.string.app_name)) {
            it.addView(icon(this, R.drawable.ic_settings, getString(R.string.settings)) { showSettings() })
        }
        home.addView(bar)
        val body = scrolling(bar, home)
        homeStatus = column(this).also { body.addView(it) }
        body.addView(sectionTitle(this, R.string.recent))
        homeRows = column(this).also { body.addView(it) }
        emptyHome = text(this, color = R.color.ink2).apply { setText(R.string.history_empty) }
        body.addView(emptyHome)
        allDictations = rowButton(this, getString(R.string.all_dictations), chevron = true) { showHistory(false) }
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
        emptyHome.visibility = if (items.isEmpty() && app.dictation.loaded) View.VISIBLE else View.GONE
        allDictations.visibility = if (items.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun bindHomeStatus(health: Health, preview: Boolean) {
        val parent = homeStatus
        parent.removeAllViews()
        if (preview) {
            readyStatus(parent)
        } else if (!health.enabled) {
            parent.addView(statusBand(R.string.service_off_title, R.string.service_off_detail, R.string.open_accessibility_settings, failure = true) {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            })
        } else if (!health.running) {
            val restarting = health.selfHeal && watchdogAwaiting
            parent.addView(statusBand(R.string.service_stopped_title,
                if (restarting) R.string.service_restarting_detail else R.string.service_stopped_detail,
                if (restarting) null else if (health.selfHeal) R.string.open_accessibility_settings else R.string.open_autostart, failure = true) {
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
        val failed = recentFailures(app.dictation.items, now) { app.dictation.willRetry(it, now) }
        if (failed > 0) attentionRow(parent, R.string.state_failure_symbol, R.plurals.recent_failures, failed, R.color.red)
        if (pending > 0) attentionRow(parent, R.string.state_progress_symbol, R.plurals.pending_retries, pending, R.color.gold)
    }

    private fun attentionRow(parent: LinearLayout, symbol: Int, words: Int, count: Int, color: Int) =
        parent.addView(rowButton(this, getString(symbol, resources.getQuantityString(words, count, count)), chevron = true) {
            showHistory(true)
        }.apply { setTextColor(getColor(color)) },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12) })

    private fun readyStatus(parent: LinearLayout) {
        parent.addView(text(this).apply {
            text = getString(R.string.state_done_symbol, getString(R.string.status_ready))
        })
        parent.addView(text(this, 14f, R.color.ink2).apply { setText(R.string.status_ready_detail) })
    }

    private fun showHistory(attention: Boolean) {
        screen = Screen.HISTORY
        attentionOnly = attention
        root.removeAllViews()
        val bar = topBar(getString(R.string.history), back = true)
        root.addView(bar)
        val body = column(this)
        root.addView(body, matchWidth(1f))
        val chips = column(this, vertical = false).apply { setPadding(dp(16), 0, dp(16), dp(12)) }
        chips.addView(actionButton(this, R.string.filter_all) { attentionOnly = false; historyAdapter?.notifyDataSetChanged() })
        chips.addView(actionButton(this, R.string.filter_attention) { attentionOnly = true; historyAdapter?.notifyDataSetChanged() },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(8) })
        body.addView(chips)
        val empty = text(this, color = R.color.ink2).apply { gravity = Gravity.CENTER; setPadding(dp(16), 0, dp(16), 0) }
        val list = ListView(this)
        keylineScroller(list, bar)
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
            chip.background = panel(this, if (selected) R.color.border else R.color.bg, if (selected) R.color.text else R.color.border)
                .apply { cornerRadius = dp(5).toFloat() }
            (chip as Button).setTextColor(getColor(if (selected) R.color.text else R.color.muted))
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
        // At large font the note goes under the title so the title keeps its size and line.
        val largeFont = resources.configuration.fontScale >= 1.5f
        val bar = topBar(getString(R.string.settings), back = true,
            belowTitle = if (largeFont) text(this, 14f, R.color.muted).apply { setText(R.string.saves_automatically) } else null) {
            if (!largeFont) it.addView(text(this, 12f, R.color.ink2).apply {
                setText(R.string.saves_automatically)
                gravity = Gravity.END
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        }
        root.addView(bar)
        val body = scrolling(bar)
        val config = app.prefs.config()
        val uri = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        val password = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        body.addView(sectionTitle(this, R.string.section_server))
        val base = labeledField(body, R.string.base_urls, config.transcription.base, R.string.base_urls_helper,
            uri or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS)
        val model = labeledField(body, R.string.model, config.transcription.model)
        val key = labeledField(body, R.string.api_key, config.transcription.key, type = password)
        val language = labeledField(body, R.string.language, config.language).apply {
            setHint(R.string.language_hint)
            setHintTextColor(getColor(R.color.muted))
        }
        body.addView(sectionTitle(this, R.string.section_cleanup))
        val checkedStates = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
        val cleanupEnabled = Switch(this).apply {
            setText(R.string.cleanup)
            setTextColor(getColor(R.color.text))
            minHeight = dp(48)
            isChecked = config.cleanupEnabled
            thumbTintList = ColorStateList(checkedStates, intArrayOf(getColor(R.color.text), getColor(R.color.ink2)))
            trackTintList = ColorStateList(checkedStates, intArrayOf(getColor(R.color.ink2), getColor(R.color.muted)))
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
        // Self-heal is optional, so it never counts.
        val count = listOf(serviceOn, health.microphone, health.notifications, health.battery, health.autostart).count { !it }
        val summary = if (count == 0) getString(R.string.all_good) else resources.getQuantityString(R.plurals.needs_attention, count, count)
        val summaryText = getString(if (count == 0) R.string.state_done_symbol else R.string.state_progress_symbol, summary)
        val summaryRow = rowButton(this, summaryText) {
            settingsExpanded = !settingsExpanded
            refreshPhoneSetup(health)
        }.apply {
            setTextColor(getColor(if (count == 0) R.color.text else R.color.gold))
            setCompoundDrawablesRelativeWithIntrinsicBounds(0, 0, if (settingsExpanded) R.drawable.ic_chevron_open else R.drawable.ic_chevron, 0)
            stateDescription = getString(if (settingsExpanded) R.string.expanded else R.string.collapsed)
        }
        container.addView(summaryRow)
        if (!settingsExpanded) return
        val rows = column(this).apply {
            dividerDrawable = getDrawable(R.drawable.row_divider)
            showDividers = LinearLayout.SHOW_DIVIDER_MIDDLE
        }
        container.addView(rows)
        if (!serviceOn) rows.addView(checkRow(R.string.accessibility, if (health.enabled) R.string.stopped else R.string.off,
            R.string.open_accessibility_settings, listOf(text(this, 14f, R.color.muted).apply {
                setText(R.string.accessibility_reason); setPadding(0, dp(4), 0, 0)
            })) { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) })
        if (!health.microphone) rows.addView(checkRow(R.string.microphone, R.string.not_granted,
            R.string.allow_microphone) { requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1) })
        if (!health.notifications) rows.addView(checkRow(R.string.notifications, R.string.not_granted,
            R.string.allow_notifications) { requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 2) })
        if (!health.battery) rows.addView(checkRow(R.string.battery, R.string.restricted, R.string.remove_limits,
            listOf(text(this, 14f, R.color.muted).apply { setText(R.string.battery_reason); setPadding(0, dp(4), 0, 0) })) { requestBatteryExemption() })
        rows.addView(checkRow(R.string.autostart, if (health.autostart) R.string.opened else R.string.not_confirmed, R.string.open_autostart_settings,
            listOf(text(this, 14f, R.color.muted).apply { setText(R.string.autostart_required); setPadding(0, dp(4), 0, 0) }),
            needed = !health.autostart, onAction = ::openAutostart))
        if (!health.selfHeal) {
            container.addView(sectionTitle(this, R.string.optional).apply { setTextColor(getColor(R.color.muted)) })
            val command = text(this, 13f, R.color.ink2).apply {
                setText(R.string.grant_command)
                typeface = Typeface.MONOSPACE
                setTextIsSelectable(true)
                setPadding(0, dp(4), 0, 0)
            }
            val copy = copyButton(this, R.string.copy_command) { command.text.toString() }
            container.addView(checkRow(getString(R.string.self_heal), copy,
                listOf(text(this, 14f, R.color.muted).apply { setText(R.string.self_heal_how); setPadding(0, dp(4), 0, 0) }, command)))
        }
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
        val bar = topBar(getString(R.string.error_log), back = true)
        root.addView(bar)
        val log = column(this).apply {
            dividerDrawable = getDrawable(R.drawable.row_divider)
            showDividers = LinearLayout.SHOW_DIVIDER_MIDDLE
            // Room under the last entry so it can scroll fully clear of the button bar.
            setPadding(0, 0, 0, dp(16))
        }
        root.addView(ScrollView(this).apply { addView(log); keylineScroller(this, bar) }, matchWidth(1f))
        // A visible edge between the scrolling log and the buttons, like the line under the top bar.
        root.addView(View(this).apply { setBackgroundColor(getColor(R.color.border)) },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1))
        var raw = ""
        val copy = actionButton(this, R.string.copy_log, primary = true) { app.copy(raw, showToast = false) }
        copy.isEnabled = false
        fun showLog(entries: List<String>) {
            raw = entries.joinToString("\n\n")
            copy.isEnabled = entries.isNotEmpty()
            log.removeAllViews()
            if (entries.isEmpty()) log.addView(text(this, 13f, R.color.ink2).apply { setText(R.string.no_errors) })
            val format = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
            for (entry in entries) {
                val (time, message) = logEntry(entry)
                log.addView(column(this).apply {
                    setPadding(0, dp(12), 0, dp(12))
                    if (time != null) addView(text(this@MainActivity, 13f, R.color.muted).apply { text = format.format(Date.from(time)) })
                    addView(text(this@MainActivity, 13f, R.color.ink2).apply {
                        text = message
                        typeface = Typeface.MONOSPACE
                        setTextIsSelectable(true)
                    })
                })
            }
        }
        val clear = actionButton(this, R.string.clear) {
            AlertDialog.Builder(this).setTitle(R.string.clear_log_title).setMessage(R.string.clear_log_detail)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.clear) { _, _ ->
                    app.diagnostics.execute {
                        app.safe("Clear log") {
                            app.clearLog()
                            app.main.post { showLog(emptyList()) }
                        }
                    }
                }.show()
        }
        val stack = resources.configuration.fontScale >= 1.5f
        root.addView(column(this, stack).apply {
            setPadding(dp(16), dp(16), dp(16), 0)
            addView(copy, if (stack) matchWidth() else LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(clear, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                if (stack) topMargin = dp(16) else marginStart = dp(16)
                gravity = Gravity.END
            })
        })
        app.diagnostics.execute {
            app.safe("Read log") {
                val entries = app.crashEntries()
                app.main.post { showLog(entries) }
            }
        }
    }

    private fun topBar(title: String, back: Boolean = false, belowTitle: View? = null,
        trailing: (LinearLayout) -> Unit = {}) = column(this, false).apply {
        minimumHeight = dp(72)
        // With a line under the title, the arrow stays on the title line.
        gravity = if (belowTitle == null) Gravity.CENTER_VERTICAL else Gravity.TOP
        // The back glyph is inset 16 dp inside its 48 dp button, so the button starts at the edge to put it on the keyline.
        setPadding(if (back) 0 else dp(16), 0, dp(16), 0)
        if (back) addView(icon(this@MainActivity, R.drawable.ic_back, getString(R.string.back)) { navigateBack() })
        val heading = text(this@MainActivity, 21f).apply {
            text = title
            isAccessibilityHeading = true
            typeface = Typeface.DEFAULT_BOLD
        }
        addView(if (belowTitle == null) heading else column(this@MainActivity).apply { addView(heading); addView(belowTitle) },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        trailing(this)
    }

    private fun scrolling(bar: View, parent: LinearLayout = root) = column(this).also {
        parent.addView(ScrollView(this).apply {
            isFillViewport = true
            addView(it, matchWidth())
            keylineScroller(this, bar)
        }, matchWidth(1f))
    }

    // The keyline padding sits on the scroller so its scrollbar draws in the margin, not over rows and fields.
    private fun keylineScroller(scroller: View, bar: View) {
        scroller.setPadding(dp(16), 0, dp(16), 0)
        scroller.scrollBarStyle = View.SCROLLBARS_OUTSIDE_OVERLAY
        val line = getDrawable(R.drawable.top_bar_line)
        scroller.setOnScrollChangeListener { view, _, _, _, _ -> bar.background = if (view.canScrollVertically(-1)) line else null }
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

    // A needed check gets the gold progress shape, like the summary line.
    private fun checkRow(label: Int, state: Int, action: Int, details: List<View> = emptyList(), needed: Boolean = true, onAction: () -> Unit) =
        checkRow(getString(R.string.row_detail, getString(label), getString(state)).let { if (needed) getString(R.string.state_progress_symbol, it) else it },
            actionButton(this, action, false, onAction), details, if (needed) R.color.gold else R.color.text)

    // One check: its words, then its button below them, left-aligned.
    private fun checkRow(title: String, button: View, details: List<View>, color: Int = R.color.text) = column(this).apply {
        setPadding(0, dp(12), 0, dp(12))
        addView(text(this@MainActivity, color = color).apply { text = title })
        details.forEach(::addView)
        addView(button, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(8)
        })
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

    private fun EditText.value() = text.toString().trim()
    private fun matchWidth(weight: Float = 0f) = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
        if (weight == 0f) LinearLayout.LayoutParams.WRAP_CONTENT else 0, weight)
}

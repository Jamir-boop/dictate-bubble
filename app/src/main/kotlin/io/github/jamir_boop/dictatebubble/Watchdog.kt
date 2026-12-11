package io.github.jamir_boop.dictatebubble

import android.Manifest
import android.accessibilityservice.AccessibilityServiceInfo
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.provider.Settings
import android.view.accessibility.AccessibilityManager

internal object Watchdog {
    private const val JOB_ID = 10
    private val waiting = mutableListOf<() -> Unit>()
    private var checking = false

    private fun component(context: Context) = ComponentName(context, BubbleService::class.java)

    fun running(context: Context): Boolean = context.getSystemService(AccessibilityManager::class.java)
        .getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
        .any { info ->
            val service = info.resolveInfo.serviceInfo
            ComponentName(service.packageName, service.name) == component(context)
        }

    fun enabled(context: Context): Boolean = enabledServices(services(context)).any {
        ComponentName.unflattenFromString(it) == component(context)
    }

    fun canHeal(context: Context) = context.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED

    fun schedule(context: Context) {
        val scheduler = context.getSystemService(JobScheduler::class.java)
        if (scheduler.getPendingJob(JOB_ID) == null) {
            val job = JobInfo.Builder(JOB_ID, ComponentName(context, WatchdogJob::class.java))
                .setPeriodic(15 * 60_000L).setPersisted(true).build()
            check(scheduler.schedule(job) == JobScheduler.RESULT_SUCCESS) { "Could not schedule watchdog" }
        }
    }

    fun checkLater(app: App, done: (() -> Unit)? = null) {
        if (done != null) waiting.add(done)
        if (checking) return
        checking = true
        app.main.postDelayed({
            var toggling = false
            try {
                app.safe("Watchdog check") {
                    if (!app.prefs.store.getBoolean("wantService", false) || running(app)) return@safe
                    if (!canHeal(app)) {
                        app.notifications.serviceOff()
                        return@safe
                    }
                    val name = component(app).flattenToString()
                    writeServices(app, updateEnabledServices(currentServices(app), name, add = false))
                    toggling = app.main.postDelayed({
                        try {
                            app.safe("Watchdog restore service") {
                                check(Settings.Secure.putInt(app.contentResolver, Settings.Secure.ACCESSIBILITY_ENABLED, 1)) {
                                    "Could not enable accessibility"
                                }
                                writeServices(app, updateEnabledServices(currentServices(app), name, add = true))
                                app.log(app.getString(R.string.watchdog_restarted))
                            }
                        } finally {
                            complete(app)
                        }
                    }, 1_000)
                }
            } finally {
                if (!toggling) complete(app)
            }
        }, 2_000)
    }

    private fun complete(app: App) {
        val listeners = waiting.toList()
        waiting.clear()
        checking = false
        listeners.forEach { app.safe("Watchdog finished", it) }
        app.changed()
    }

    private fun services(context: Context): String? =
        Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)

    private fun currentServices(context: Context): String = enabledServices(services(context)).joinToString(":") {
        if (ComponentName.unflattenFromString(it) == component(context)) component(context).flattenToString() else it
    }

    private fun writeServices(app: App, value: String) {
        check(Settings.Secure.putString(app.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, value)) {
            "Could not update enabled accessibility services"
        }
    }
}

class WatchdogJob : JobService() {
    private var active: JobParameters? = null

    override fun onStartJob(params: JobParameters): Boolean {
        var started = false
        app.safe("Start watchdog job") {
            active = params
            Watchdog.checkLater(app) {
                if (active === params) {
                    active = null
                    jobFinished(params, false)
                }
            }
            started = true
        }
        return started
    }

    override fun onStopJob(params: JobParameters): Boolean {
        app.safe("Stop watchdog job") { if (active === params) active = null }
        return false
    }
}

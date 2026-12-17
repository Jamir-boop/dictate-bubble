package io.github.jamir_boop.dictatebubble

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.widget.Toast
import org.json.JSONArray
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.Instant
import java.util.concurrent.Executors

internal val android.content.Context.app: App get() = applicationContext as App

class App : Application() {
    internal val main = Handler(Looper.getMainLooper())
    internal val prefs by lazy { Prefs(this) }
    internal val notifications by lazy { Notifications(this) }
    internal val dictation by lazy { Dictation(this) }
    internal var bubble: BubbleService? = null
    internal val onChanged = mutableSetOf<() -> Unit>()

    internal val diagnostics = Executors.newSingleThreadExecutor()
    private val logLock = Any()
    private val logFile get() = File(filesDir, "crash.json")

    override fun onCreate() {
        super.onCreate()
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                log("Uncaught on ${thread.name}", error)
            } finally {
                previous?.uncaughtException(thread, error)
            }
        }
        safe("Notification channels") { notifications.createChannels() }
        safe("History startup") { dictation.recover() }
        safe("Retry on startup") { scheduleRetry() }
        safe("Watch network availability") {
            val request = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                .build()
            getSystemService(ConnectivityManager::class.java).registerNetworkCallback(request,
                object : ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(network: Network) = safe("Network available") { scheduleRetry() }
                }, main)
        }
        safe("Schedule watchdog") { Watchdog.schedule(this) }
    }

    private val retry = Runnable { safe("Retry network failures") { dictation.retryPendingNetworkFailures() } }

    private fun scheduleRetry() {
        main.removeCallbacks(retry)
        main.postDelayed(retry, 5_000)
    }

    internal inline fun safe(label: String, action: () -> Unit) {
        try {
            action()
        } catch (error: Throwable) {
            log(label, error)
        }
    }

    internal fun log(label: String, error: Throwable? = null, failure: Boolean = error != null) {
        try {
            val message = redact(
                if (error == null) label else "$label\n${error.stackTraceToString()}", prefs.config().keys,
            ).take(16_000)
            if (failure) Log.e("DictateBubble", message) else Log.i("DictateBubble", message)
            synchronized(logLock) {
                val old = try {
                    readLog()
                } catch (_: Exception) {
                    JSONArray()
                }
                val entries = JSONArray().put("${Instant.now()} $message")
                for (i in 0 until minOf(old.length(), 19)) entries.put(old.getString(i))
                writeAtomically(logFile, entries.toString())
            }
        } catch (_: Throwable) {
            // Never print an exception that could contain a provider key.
            Log.e("DictateBubble", "Could not write diagnostic log")
        }
    }

    private fun readLog() = if (logFile.exists()) JSONArray(logFile.readText()) else JSONArray()

    internal fun logEntryCount(): Int = synchronized(logLock) { readLog().length() }

    internal fun crashText(): String = synchronized(logLock) {
        val entries = readLog()
        (0 until entries.length()).joinToString("\n\n") { entries.getString(it) }
    }

    internal fun clearLog() = synchronized(logLock) { writeAtomically(logFile, "[]") }

    internal fun changed() {
        onChanged.toList().forEach { listener -> safe("State listener", listener) }
    }

    internal fun copy(text: String, showToast: Boolean = true) {
        getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(getString(R.string.app_name), text))
        if (showToast) Toast.makeText(this, R.string.copied, Toast.LENGTH_SHORT).show()
    }
}

internal fun writeAtomically(file: File, text: String) {
    val temp = File(file.parentFile, "${file.name}.tmp")
    FileOutputStream(temp).use {
        it.write(text.toByteArray())
        it.fd.sync()
    }
    Files.move(temp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
}

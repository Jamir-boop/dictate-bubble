package io.github.jamir_boop.dictatebubble

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = context.app.safe("Boot completed") {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) {
            val pending = goAsync()
            Watchdog.checkLater(context.app, pending::finish)
        }
    }
}

class RetryReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = context.app.safe("Notification retry") {
        intent.data?.schemeSpecificPart?.let { context.app.dictation.retry(it) }
    }
}

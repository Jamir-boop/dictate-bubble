package io.github.jamir_boop.dictatebubble

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings

internal const val RECORDING_NOTIFICATION_ID = 1

internal class Notifications(private val app: App) {
    private val manager get() = app.getSystemService(NotificationManager::class.java)

    fun createChannels() {
        manager.createNotificationChannel(NotificationChannel("recording", app.getString(R.string.recording_channel), NotificationManager.IMPORTANCE_LOW))
        manager.createNotificationChannel(NotificationChannel("status", app.getString(R.string.status_channel), NotificationManager.IMPORTANCE_DEFAULT))
    }

    fun recording(): Notification = builder("recording", R.string.recording)
        .setOngoing(true)
        .setContentIntent(openApp())
        .build()

    fun recordingFailed(error: String) = post(null, 2, status(R.string.recording_failed, error).build())

    fun transcriptionFailed(id: String, error: String) {
        val retry = PendingIntent.getBroadcast(app, 0,
            Intent(app, RetryReceiver::class.java).setData(Uri.fromParts("dictate-retry", id, null)), PendingIntent.FLAG_IMMUTABLE)
        val action = Notification.Action.Builder(null, app.getString(R.string.retry), retry).build()
        post(id, 3, status(R.string.transcription_failed, error).addAction(action).build())
    }

    fun recovered(id: String, text: String) = post(id, 5, status(R.string.recovered, text).build())

    fun clearFailure(id: String) = manager.cancel(id, 3)

    fun serviceOff() {
        val settings = PendingIntent.getActivity(app, 0, Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS), PendingIntent.FLAG_IMMUTABLE)
        post(null, 4, builder("status", R.string.off_notification)
            .setStyle(Notification.BigTextStyle().bigText(app.getString(R.string.off_notification)))
            .setContentIntent(settings).setAutoCancel(true).setOnlyAlertOnce(true).build())
    }

    fun clearServiceOff() = manager.cancel(4)

    private fun builder(channel: String, title: Int) = Notification.Builder(app, channel)
        .setContentTitle(app.getString(title)).setSmallIcon(R.drawable.ic_mic)

    private fun status(title: Int, error: String) = builder("status", title).setContentText(error)
        .setStyle(Notification.BigTextStyle().bigText(error)).setContentIntent(openApp()).setAutoCancel(true)

    private fun openApp() = PendingIntent.getActivity(app, 0, Intent(app, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)

    @SuppressLint("MissingPermission")
    private fun post(tag: String?, id: Int, notification: Notification) {
        if (app.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) {
            manager.notify(tag, id, notification)
        }
    }
}

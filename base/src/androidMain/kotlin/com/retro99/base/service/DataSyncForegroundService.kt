package com.retro99.base.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder

/**
 * A started service that keeps Parrot's background work (downloads, voice downloads, chapter
 * preparation, copies) alive as a `dataSync` foreground service, with one notification.
 *
 * Android 15+ allows `dataSync` 6 hours a day. When that runs out it calls [onTimeout], and an
 * app whose service is still running a few seconds later crashes
 * (`ForegroundServiceDidNotStopInTimeException`), so every such service stops there. Once the
 * time is used up, a new [startForegroundDataSync] is refused until Parrot is next in front.
 */
abstract class DataSyncForegroundService : Service() {
    protected abstract val notificationId: Int

    protected val notifications: NotificationManager
        get() = getSystemService(NotificationManager::class.java)

    protected fun createChannel(id: String, name: String, description: String? = null) {
        notifications.createNotificationChannel(
            NotificationChannel(id, name, NotificationManager.IMPORTANCE_LOW).apply {
                description?.let { this.description = it }
            },
        )
    }

    /**
     * False when Android refused (from the background on Android 12+, or with the day's time
     * used up); the service has then stopped itself.
     */
    protected fun startForegroundDataSync(notification: Notification): Boolean = try {
        startForeground(notificationId, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        true
    } catch (_: IllegalStateException) {
        // ForegroundServiceStartNotAllowedException is an IllegalStateException.
        stopSelf()
        false
    }

    /** Takes the notification down and stops the service. */
    protected fun stopForegroundAndSelf() {
        stopForeground(STOP_FOREGROUND_REMOVE)
        notifications.cancel(notificationId)
        stopSelf()
    }

    /** The day's time ran out; stop here what the service itself runs. It stops right after. */
    protected open fun onDataSyncTimeout() = Unit

    final override fun onTimeout(startId: Int, fgsType: Int) {
        onDataSyncTimeout()
        stopForegroundAndSelf()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}

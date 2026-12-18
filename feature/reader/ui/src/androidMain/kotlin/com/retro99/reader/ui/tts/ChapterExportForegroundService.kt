package com.retro99.reader.ui.tts

import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import androidx.core.content.ContextCompat
import co.touchlab.kermit.Logger
import com.retro99.base.AppInitializer
import com.retro99.base.service.DataSyncForegroundService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableSharedFlow
import org.koin.android.ext.android.inject
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single
import com.retro99.translations.R as TranslationsR

/**
 * Keeps Parrot alive while a chapter is exported with the app in the background (QA-BUG-0887), with a progress
 * notification and Cancel. The export itself runs in the reader; this only holds the process and shows it.
 */
class ChapterExportForegroundService : DataSyncForegroundService() {
    override val notificationId = NOTIFICATION_ID

    private val keepAlive: AndroidChapterExportKeepAlive by inject()

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_CANCEL -> keepAlive.requestCancel()
            ACTION_STOP -> stopForegroundAndSelf()
            else -> {
                keepAlive.createChannel()
                // Refused (started from the background, or the day's time used up): the export goes on while Parrot runs.
                startForegroundDataSync(keepAlive.notification(0, 0))
            }
        }
        return START_NOT_STICKY
    }

    override fun onDataSyncTimeout() = keepAlive.requestCancel()

    companion object {
        internal const val NOTIFICATION_ID = 2006
        internal const val CHANNEL_ID = "chapter_audio_export"
        private const val ACTION_CANCEL = "com.retro99.reader.CANCEL_CHAPTER_EXPORT"
        private const val ACTION_STOP = "com.retro99.reader.STOP_CHAPTER_EXPORT"
        private const val REQUEST_OPEN = 2006
        private const val REQUEST_CANCEL = 2007

        internal fun startIntent(context: Context) = Intent(context, ChapterExportForegroundService::class.java)
        internal fun stopIntent(context: Context) = startIntent(context).setAction(ACTION_STOP)
        internal fun cancelIntent(context: Context) = startIntent(context).setAction(ACTION_CANCEL)
        internal fun cancelRequest(context: Context): PendingIntent =
            PendingIntent.getService(context, REQUEST_CANCEL, cancelIntent(context), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        internal fun openRequest(context: Context): PendingIntent? =
            context.packageManager.getLaunchIntentForPackage(context.packageName)?.let { launch ->
                PendingIntent.getActivity(context, REQUEST_OPEN, launch, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            }
    }
}

/** Android's [ChapterExportKeepAlive]: the foreground service, its notification, and a wake lock so the screen can be off. */
@Single(binds = [ChapterExportKeepAlive::class])
class AndroidChapterExportKeepAlive(@Provided private val context: Context) : ChapterExportKeepAlive {
    private val cancels = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    override val cancelRequests = cancels

    private val notifications by lazy { context.getSystemService(android.app.NotificationManager::class.java) }

    // A foreground service keeps the process, not the CPU. Taken again on each update, so the timeout only ends a run that stopped updating.
    private val wakeLock by lazy {
        context.getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Parrot:ChapterExport")
            .apply { setReferenceCounted(false) }
    }

    internal fun requestCancel() {
        cancels.tryEmit(Unit)
    }

    internal fun createChannel() {
        notifications.createNotificationChannel(
            android.app.NotificationChannel(
                ChapterExportForegroundService.CHANNEL_ID,
                context.getString(TranslationsR.string.tts_chapter_export_channel_name),
                android.app.NotificationManager.IMPORTANCE_LOW,
            ),
        )
    }

    internal fun notification(completed: Int, total: Int): Notification =
        Notification.Builder(context, ChapterExportForegroundService.CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(context.getString(TranslationsR.string.tts_chapter_export_notification_title))
            .setContentText(if (total > 0) context.getString(TranslationsR.string.tts_chapter_export_notification_progress, completed, total) else null)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_PROGRESS)
            .setProgress(total.coerceAtLeast(0), completed.coerceAtLeast(0), total <= 0)
            .setContentIntent(ChapterExportForegroundService.openRequest(context))
            .addAction(
                Notification.Action.Builder(
                    null,
                    context.getString(TranslationsR.string.tts_chapter_export_notification_cancel),
                    ChapterExportForegroundService.cancelRequest(context),
                ).build(),
            )
            .build()

    override fun start() {
        createChannel()
        ContextCompat.startForegroundService(context, ChapterExportForegroundService.startIntent(context))
        // After the service started: a refused start must not leave the lock held.
        wakeLock.acquire(WAKE_LOCK_TIMEOUT_MS)
    }

    override fun update(completed: Int, total: Int) {
        wakeLock.acquire(WAKE_LOCK_TIMEOUT_MS)
        notifications.notify(ChapterExportForegroundService.NOTIFICATION_ID, notification(completed, total))
    }

    override fun stop() {
        if (wakeLock.isHeld) wakeLock.release()
        try {
            context.startService(ChapterExportForegroundService.stopIntent(context))
        } catch (error: Exception) {
            // Not running, and not allowed to start from the background: nothing to stop.
            Logger.withTag("ChapterExportKeepAlive").w(error) { "Could not reach the export service" }
        }
        notifications.cancel(ChapterExportForegroundService.NOTIFICATION_ID)
    }

    private companion object {
        const val WAKE_LOCK_TIMEOUT_MS = 10 * 60 * 1000L
    }
}

/** A killed export (no dialog left to close it) left its folder in the cache: gone at the next app start (QA-BUG-0887). */
@Single(binds = [AppInitializer::class])
class ChapterExportLeftoverPurge(private val cache: TtsCacheDirectory) : AppInitializer {
    override fun initialize() {
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch { runCatching { purgeChapterExportLeftovers(cache.path) } }
    }
}

package com.retro99.reader.ui.m4b

import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.retro99.base.service.DataSyncForegroundService
import com.retro99.books.domain.audiobook.AudiobookMakeProgress
import com.retro99.books.domain.audiobook.AudiobookMaker
import com.retro99.books.domain.audiobook.AudiobookStep
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import com.retro99.translations.StringRes
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.getString
import org.koin.mp.KoinPlatform
import resources.translations.m4b_notification_channel
import resources.translations.m4b_step_joining
import resources.translations.m4b_step_saving
import resources.translations.m4b_step_uploading
import resources.translations.m4b_step_preparing
import resources.translations.m4b_notification_title

/**
 * Keeps the audiobook job alive while Parrot is in the background (the same `dataSync` pattern as copies and
 * downloads). The job runs in [AndroidM4bBuilder]; this follows its progress and stops when it ends.
 */
class M4bForegroundService : DataSyncForegroundService() {
    override val notificationId = NOTIFICATION_ID
    private val maker: AudiobookMaker by lazy { KoinPlatform.getKoin().get() }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var watching: Job? = null
    private var lastStartId = 0

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        createChannel(CHANNEL, runBlocking { getString(StringRes.m4b_notification_channel) })
        if (!startForegroundDataSync(notification(maker.progress.value))) return START_NOT_STICKY
        if (watching == null) {
            watching = scope.launch {
                maker.progress.collect { progress ->
                    if (m4bServiceRuns(progress)) notifications.notify(NOTIFICATION_ID, notification(progress)) else stop()
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun stop() {
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelfResult(lastStartId)
    }

    override fun onDataSyncTimeout() = maker.cancel()

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun notification(progress: AudiobookMakeProgress): Notification {
        val working = progress as? AudiobookMakeProgress.Working
        val open = packageManager.getLaunchIntentForPackage(packageName)?.let { launch ->
            PendingIntent.getActivity(this, NOTIFICATION_ID, launch, PendingIntent.FLAG_IMMUTABLE)
        }
        val step = runBlocking {
            when (working?.step) {
                AudiobookStep.Joining -> getString(StringRes.m4b_step_joining)
                AudiobookStep.Saving -> getString(StringRes.m4b_step_saving)
                AudiobookStep.Uploading -> getString(StringRes.m4b_step_uploading)
                AudiobookStep.Preparing -> getString(StringRes.m4b_step_preparing, (working.done + 1).toInt(), working.total.toInt())
                null -> getString(StringRes.m4b_notification_title)
            }
        }
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(runBlocking { getString(StringRes.m4b_notification_title) })
            .setContentText(step)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .apply { if (working != null && working.total > 0) setProgress(100, (working.done * 100 / working.total).toInt(), false) }
            .setContentIntent(open)
            .build()
    }

    companion object {
        private const val NOTIFICATION_ID = 7421
        private const val CHANNEL = "m4b"

        fun start(context: Context) {
            context.startForegroundService(Intent(context, M4bForegroundService::class.java))
        }
    }
}

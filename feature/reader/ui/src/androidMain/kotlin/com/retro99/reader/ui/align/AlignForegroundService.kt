package com.retro99.reader.ui.align

import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.retro99.base.service.DataSyncForegroundService
import com.retro99.books.domain.pairing.NarrationPairer
import com.retro99.books.domain.pairing.PairStage
import com.retro99.books.domain.pairing.PairState
import com.retro99.translations.StringRes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.getString
import org.koin.mp.KoinPlatform
import resources.translations.pair_notification_channel
import resources.translations.pair_notification_done
import resources.translations.pair_notification_title
import resources.translations.pair_step_audio
import resources.translations.pair_step_build
import resources.translations.pair_step_import
import resources.translations.pair_step_model
import resources.translations.pair_step_speech
import resources.translations.pair_stop

/**
 * Keeps the pairing alive while Parrot is in the background (the same `dataSync` pattern as the audiobook maker).
 * The job runs in [AndroidNarrationPairer]; this follows its state, shows its progress and stops when it ends.
 * A finished pairing leaves one "ready" notification that opens Parrot.
 */
class AlignForegroundService : DataSyncForegroundService() {
    override val notificationId = NOTIFICATION_ID
    private val pairer: NarrationPairer by lazy { KoinPlatform.getKoin().get() }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var watching: Job? = null
    private var lastStartId = 0

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        if (intent?.action == ACTION_STOP) pairer.cancel()
        createChannel(CHANNEL, runBlocking { getString(StringRes.pair_notification_channel) })
        if (!startForegroundDataSync(notification(pairer.state.value as? PairState.Working))) return START_NOT_STICKY
        if (watching == null) {
            watching = scope.launch {
                pairer.state.collect { state ->
                    if (state is PairState.Working) {
                        notifications.notify(NOTIFICATION_ID, notification(state))
                    } else {
                        if (state is PairState.Done) notifications.notify(DONE_ID, doneNotification())
                        stopForeground(STOP_FOREGROUND_REMOVE)
                        stopSelfResult(lastStartId)
                    }
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onDataSyncTimeout() = pairer.cancel()

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun openApp(): PendingIntent? =
        packageManager.getLaunchIntentForPackage(packageName)?.let { PendingIntent.getActivity(this, NOTIFICATION_ID, it, PendingIntent.FLAG_IMMUTABLE) }

    private fun notification(working: PairState.Working?): Notification {
        val text = runBlocking {
            when (working?.stage) {
                PairStage.Model -> getString(StringRes.pair_step_model)
                PairStage.Audio -> getString(StringRes.pair_step_audio)
                PairStage.Speech -> getString(StringRes.pair_step_speech, "${(working.fraction * 100).toInt()}%")
                PairStage.Build -> getString(StringRes.pair_step_build)
                PairStage.Import -> getString(StringRes.pair_step_import)
                null -> getString(StringRes.pair_notification_title)
            }
        }
        val stop = PendingIntent.getService(this, STOP_REQUEST, Intent(this, AlignForegroundService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(runBlocking { getString(StringRes.pair_notification_title) })
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(100, ((working?.fraction ?: 0f) * 100).toInt(), working == null || working.stage != PairStage.Speech && working.stage != PairStage.Model)
            .setContentIntent(openApp())
            .addAction(Notification.Action.Builder(null, runBlocking { getString(StringRes.pair_stop) }, stop).build())
            .build()
    }

    private fun doneNotification(): Notification = Notification.Builder(this, CHANNEL)
        .setSmallIcon(android.R.drawable.stat_sys_download_done)
        .setContentTitle(runBlocking { getString(StringRes.pair_notification_title) })
        .setContentText(runBlocking { getString(StringRes.pair_notification_done) })
        .setAutoCancel(true)
        .setContentIntent(openApp())
        .build()

    companion object {
        private const val NOTIFICATION_ID = 4107
        private const val DONE_ID = 4108
        private const val STOP_REQUEST = 4109
        private const val CHANNEL = "align"
        private const val ACTION_STOP = "com.retro99.reader.ui.align.STOP"
    }
}

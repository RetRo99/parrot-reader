package com.retro99.books.ui.copy

import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.retro99.base.server.ServerType
import com.retro99.base.service.DataSyncForegroundService
import com.retro99.books.domain.copy.CopyJobQueue
import com.retro99.books.domain.copy.CopyKeepAlive
import com.retro99.books.domain.copy.CopyRequest
import com.retro99.books.domain.model.links.CopySource
import com.retro99.translations.StringRes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.getString
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single
import org.koin.mp.KoinPlatform
import resources.translations.copy_notification_channel
import resources.translations.copy_progress_title

/**
 * Keeps copies to other servers running while Parrot is in the background, the way
 * `DownloadForegroundService` keeps book downloads running. The copy itself runs in the copy
 * jobs; this follows [CopyJobQueue.pending] and stops itself, removing its notification, when
 * nothing is queued or running.
 */
class CopyForegroundService : DataSyncForegroundService() {
    override val notificationId = NOTIFICATION_ID
    private val queue: CopyJobQueue by lazy { KoinPlatform.getKoin().get() }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var watching: Job? = null
    private var lastStartId = 0

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        createChannel()
        // startForegroundService needs startForeground soon, on every start; the strings are cached after the first read.
        if (!startForegroundDataSync(runBlocking { notification(queue.pending.value) })) {
            // E3: refused (Android 12+): the copies wait until Parrot is in front.
            queue.keepAliveLost()
            return START_NOT_STICKY
        }
        // The copies may all have ended before this start arrived; the watch below saw that already.
        if (queue.pending.value.isEmpty()) stop()
        if (watching == null) {
            watching = scope.launch {
                queue.pending.collect { pending ->
                    if (pending.isEmpty()) {
                        stop()
                    } else {
                        notifications.notify(NOTIFICATION_ID, notification(pending))
                    }
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun stop() {
        stopForeground(STOP_FOREGROUND_REMOVE)
        // False when a newer start came in: its onStartCommand goes foreground again.
        stopSelfResult(lastStartId)
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private suspend fun notification(pending: List<CopyRequest>): Notification {
        val first = pending.firstOrNull()
        val open = packageManager.getLaunchIntentForPackage(packageName)?.let { launch ->
            PendingIntent.getActivity(this, NOTIFICATION_ID, launch, PendingIntent.FLAG_IMMUTABLE)
        }
        return Notification.Builder(this, CHANNEL_ID)
            .setContentTitle(first?.let { request -> getString(StringRes.copy_progress_title, request.target.kind()) })
            .setContentText(first?.title)
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .build()
    }

    private fun createChannel() = createChannel(CHANNEL_ID, runBlocking { getString(StringRes.copy_notification_channel) })

    companion object {
        internal const val CHANNEL_ID = "book_copies"
        internal const val NOTIFICATION_ID = 2006
    }
}

private fun CopySource.kind(): String = when (this) {
    CopySource.Library -> ServerType.ParrotCloud.displayName
    CopySource.Storyteller -> ServerType.Storyteller.displayName
    CopySource.Audiobookshelf -> ServerType.Audiobookshelf.displayName
}

/** Android's [CopyKeepAlive]: starts [CopyForegroundService], which stops itself; false when Android refused. */
@Single(binds = [CopyKeepAlive::class])
class AndroidCopyKeepAlive(
    // Lazy: graphs without an Android Context (host tests) still build the copy queue.
    @Provided private val context: Lazy<Context>,
) : CopyKeepAlive {
    override fun start(): Boolean {
        // No Context: a graph without Android (host tests), where nothing freezes the copy.
        val context = try { context.value } catch (_: Exception) { return true }
        return try {
            context.startForegroundService(Intent(context, CopyForegroundService::class.java))
            true
        } catch (_: Exception) {
            // Refused from the background (Android 12+): the copy waits until Parrot is in front (B1).
            false
        }
    }
}

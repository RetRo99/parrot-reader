package com.retro99.reader.ui.tts

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import co.touchlab.kermit.Logger
import com.retro99.base.service.DataSyncForegroundService
import com.retro99.reader.ui.tts.TtsChapterPreparationForegroundService.Companion.CANCEL_REQUEST_CODE
import com.retro99.reader.ui.tts.TtsChapterPreparationForegroundService.Companion.CHANNEL_ID
import com.retro99.reader.ui.tts.TtsChapterPreparationForegroundService.Companion.OPEN_QUEUE_REQUEST_CODE
import com.retro99.reader.ui.tts.TtsChapterPreparationForegroundService.Companion.DONE_NOTIFICATION_ID
import com.retro99.reader.ui.tts.TtsChapterPreparationForegroundService.Companion.NOTIFICATION_ID
import com.retro99.reader.ui.tts.TtsChapterPreparationForegroundService.Companion.createCancelIntent
import com.retro99.reader.ui.tts.TtsChapterPreparationForegroundService.Companion.createOpenQueueIntent
import com.retro99.reader.ui.tts.TtsChapterPreparationForegroundService.Companion.createStartIntent
import com.retro99.reader.ui.tts.TtsChapterPreparationForegroundService.Companion.createStopIntent
import kotlin.concurrent.Volatile
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single
import org.koin.android.ext.android.inject
import com.retro99.translations.R as TranslationsR

/**
 * Keeps the chapter preparation alive while the user leaves the reader, and shows its
 * progress with a Cancel action. The work itself belongs to [TtsChapterPreparationJob]; the
 * shared queue decides when this starts and stops, through [AndroidPreparationKeepAlive].
 * The notification names no book and no chapter.
 */
class TtsChapterPreparationForegroundService : DataSyncForegroundService() {
    override val notificationId = NOTIFICATION_ID

    private val job: TtsChapterPreparationJob by inject()
    private val keepAlive: AndroidPreparationKeepAlive by inject()
    private val queue: TtsChapterAudioQueue by inject()

    override fun onCreate() {
        super.onCreate()
        keepAlive.createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (preparationNotificationCommand(intent?.action)) {
            PreparationNotificationCommand.START -> startInForeground()
            PreparationNotificationCommand.FINISH -> finish()
            PreparationNotificationCommand.STOP_RUNNING_AND_HOLD -> queue.cancelFromNotification()
            null -> Unit
        }
        return START_NOT_STICKY
    }

    // Refused or timed out: the preparation goes on while Parrot runs, its notification posted by the keep-alive.
    private fun startInForeground() {
        startForegroundDataSync(keepAlive.createNotification(job.state.value))
    }

    private fun finish() = stopForegroundAndSelf()

    companion object {
        internal const val CHANNEL_ID = "chapter_audio_preparation"
        internal const val NOTIFICATION_ID = 2003
        internal const val DONE_NOTIFICATION_ID = 2004
        internal const val CANCEL_REQUEST_CODE = 2003
        internal const val OPEN_QUEUE_REQUEST_CODE = 2005

        internal const val ACTION_PREPARE = "com.retro99.reader.PREPARE_CHAPTER_AUDIO"
        internal const val ACTION_CANCEL = "com.retro99.reader.CANCEL_CHAPTER_AUDIO"
        internal const val ACTION_STOP = "com.retro99.reader.STOP_CHAPTER_AUDIO"

        fun createStartIntent(context: Context): Intent =
            Intent(context, TtsChapterPreparationForegroundService::class.java).apply {
                action = ACTION_PREPARE
            }

        internal fun createStopIntent(context: Context): Intent =
            Intent(context, TtsChapterPreparationForegroundService::class.java).apply {
                action = ACTION_STOP
            }

        internal fun createCancelIntent(context: Context): Intent =
            Intent(context, TtsChapterPreparationForegroundService::class.java).apply {
                action = ACTION_CANCEL
            }

        /**
         * The design's "Open queue". It opens the app's launcher activity with an extra the
         * app reads once it is up, rather than naming a screen this module cannot see.
         */
        internal fun createOpenQueueIntent(context: Context): Intent {
            val launcher = context.packageManager.getLaunchIntentForPackage(context.packageName)
            return (launcher ?: Intent(Intent.ACTION_MAIN)).apply {
                putExtra(EXTRA_OPEN_CHAPTER_AUDIO_QUEUE, true)
                addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }
        }

        /** Set by the notification's Open queue action; the app opens the sheet on it. */
        const val EXTRA_OPEN_CHAPTER_AUDIO_QUEUE = "com.retro99.reader.OPEN_CHAPTER_AUDIO_QUEUE"
    }
}

/**
 * Android's [PreparationKeepAlive]: [TtsChapterPreparationForegroundService] and its
 * notification. Start and stop reach the service as intents, in order, so a stop never
 * overtakes the start that has to call `startForeground`; progress is posted straight to
 * the service's notification.
 */
@Single
class AndroidPreparationKeepAlive(@Provided private val context: Context) : PreparationKeepAlive {
    private val notifications by lazy { context.getSystemService(NotificationManager::class.java) }

    /**
     * RA-14: a foreground service keeps the process, not the CPU; with the screen off the
     * phone sleeps between sentences without this. Taken again on each update, so the
     * timeout only ends a run that stopped updating.
     */
    private val wakeLock by lazy {
        context.getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Parrot:ChapterPreparation")
            .apply { setReferenceCounted(false) }
    }

    /** The last chapter title seen running, for the finished notification. */
    @Volatile private var lastTitle: String? = null

    override fun start() {
        createNotificationChannel()
        ContextCompat.startForegroundService(context, createStartIntent(context))
        // After the service started: a refused start must not leave the lock held.
        wakeLock.acquire(PREPARATION_WAKE_LOCK_TIMEOUT_MS)
    }

    override fun update(state: TtsChapterPreparationState) {
        if (state is TtsChapterPreparationState.Running && !state.isAutomatic) {
            lastTitle = state.chapterTitle
        } else if (state is TtsChapterPreparationState.Completed && !state.isAutomatic) {
            // The chapter is ready to listen to without pauses, which is worth saying once;
            // a cancel or a failure is not, because the row says it.
            showFinished(lastTitle)
        }
        if (state is TtsChapterPreparationState.Running) wakeLock.acquire(PREPARATION_WAKE_LOCK_TIMEOUT_MS)
        // While it is still the queue's turn the notification stays up, so the service
        // stays legal while the next chapter is being claimed.
        notifications.notify(NOTIFICATION_ID, createNotification(state))
    }

    override fun stop(state: TtsChapterPreparationState) {
        if (wakeLock.isHeld) wakeLock.release()
        if (state is TtsChapterPreparationState.Completed && !state.isAutomatic) showFinished(lastTitle)
        try {
            context.startService(createStopIntent(context))
        } catch (error: Exception) {
            // Not running, and not allowed to start from the background: nothing to stop.
            Logger.withTag("PreparationKeepAlive").w(error) { "Could not reach the preparation service" }
        }
        notifications.cancel(NOTIFICATION_ID)
    }

    /**
     * The owner's decision 3, overriding the design: this notification is **private**, with
     * an explicit public version attached. The public one is what a locked screen shows and
     * it names no book and no chapter; the private one is the design's "Preparing <chapter
     * title>". The visibility is set here rather than left to the channel, because a
     * channel default is a device setting and so not a promise this app can make.
     */
    internal fun createNotification(state: TtsChapterPreparationState): Notification {
        val running = state as? TtsChapterPreparationState.Running
        val cancelPendingIntent = PendingIntent.getService(
            context,
            CANCEL_REQUEST_CODE,
            createCancelIntent(context),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val queuePendingIntent = PendingIntent.getActivity(
            context,
            OPEN_QUEUE_REQUEST_CODE,
            createOpenQueueIntent(context),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val chapterTitle = running?.chapterTitle
        // The design's two actions, in its order, decided by
        // chapterPreparationNotificationActions so the list is tested rather than written
        // twice. Both belong to every version of the notification: neither names anything.
        val builder = preparingBuilder(running, chapterTitle, isPublic = false)
        chapterPreparationNotificationActions().forEach { action ->
            when (action) {
                TtsChapterPreparationNotificationAction.STOP -> builder.addAction(
                    android.R.drawable.ic_menu_close_clear_cancel,
                    context.getString(TranslationsR.string.tts_chapter_preparation_notification_stop),
                    cancelPendingIntent,
                )
                TtsChapterPreparationNotificationAction.OPEN_QUEUE -> builder.addAction(
                    android.R.drawable.ic_menu_agenda,
                    context.getString(TranslationsR.string.tts_chapter_preparation_notification_open_queue),
                    queuePendingIntent,
                )
            }
        }
        return builder
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(preparingBuilder(running, chapterTitle, isPublic = true).build())
            .build()
    }

    private fun preparingBuilder(
        running: TtsChapterPreparationState.Running?,
        chapterTitle: String?,
        isPublic: Boolean,
    ): NotificationCompat.Builder {
        val text = chapterPreparationNotificationText(running, chapterTitle, isPublic)
        return NotificationCompat.Builder(context, CHANNEL_ID)
            .setContentTitle(context.getString(titleResource(text.title), *text.titleArgs.toTypedArray()))
            .setContentText(
                text.line?.let { line ->
                    val progress = context.getString(lineResource(line), *text.args.toTypedArray())
                    // RA-37: say why it is slower rather than stand still without a word.
                    if (text.isSlowedByReading) {
                        "$progress · ${context.getString(TranslationsR.string.tts_chapter_preparation_notification_slowed)}"
                    } else {
                        progress
                    }
                },
            )
            // RA-35/36: the voice it is made in; a voice names nobody, so both versions show it.
            .setSubText(text.voiceLabel)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .apply {
                if (running == null || running.total <= 0) {
                    setProgress(0, 0, true)
                } else {
                    setProgress(running.total, running.done, false)
                }
            }
    }

    /** The design's finished notification, with the same private and public split. */
    private fun showFinished(chapterTitle: String?) {
        fun build(isPublic: Boolean): NotificationCompat.Builder {
            val text = chapterPreparationDoneText(chapterTitle, isPublic)
            return NotificationCompat.Builder(context, CHANNEL_ID)
                .setContentTitle(context.getString(titleResource(text.title), *text.titleArgs.toTypedArray()))
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setCategory(NotificationCompat.CATEGORY_STATUS)
                .setAutoCancel(true)
                .setSilent(true)
        }
        val notification = build(isPublic = false)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(build(isPublic = true).build())
            .build()
        notifications.notify(DONE_NOTIFICATION_ID, notification)
    }

    private fun titleResource(title: TtsChapterPreparationNotificationTitle): Int = when (title) {
        TtsChapterPreparationNotificationTitle.PREPARING_PUBLIC ->
            TranslationsR.string.tts_chapter_preparation_notification_title
        TtsChapterPreparationNotificationTitle.PREPARING_PRIVATE ->
            TranslationsR.string.tts_chapter_preparation_notification_title_private
        TtsChapterPreparationNotificationTitle.PREPARING_PUBLIC_QUEUE ->
            TranslationsR.string.tts_chapter_preparation_notification_title_queue
        TtsChapterPreparationNotificationTitle.PREPARING_PRIVATE_QUEUE ->
            TranslationsR.string.tts_chapter_preparation_notification_title_private_queue
        TtsChapterPreparationNotificationTitle.DONE_PUBLIC ->
            TranslationsR.string.tts_chapter_preparation_done_title
        TtsChapterPreparationNotificationTitle.DONE_PRIVATE ->
            TranslationsR.string.tts_chapter_preparation_done_title_private
    }

    private fun lineResource(line: TtsChapterPreparationNotificationLine): Int = when (line) {
        TtsChapterPreparationNotificationLine.READY_TO ->
            TranslationsR.string.tts_chapter_preparation_notification_ready_to
        TtsChapterPreparationNotificationLine.READY_TO_LEFT ->
            TranslationsR.string.tts_chapter_preparation_notification_ready_to_left
        TtsChapterPreparationNotificationLine.READY_TO_LEFT_SHORT ->
            TranslationsR.string.tts_chapter_preparation_notification_ready_to_left_short
        TtsChapterPreparationNotificationLine.READY_TO_LEFT_HOURS ->
            TranslationsR.string.tts_chapter_preparation_notification_ready_to_left_hours
        TtsChapterPreparationNotificationLine.PART_READY ->
            TranslationsR.string.tts_chapter_preparation_notification_part_ready
        TtsChapterPreparationNotificationLine.PART_READY_LEFT ->
            TranslationsR.string.tts_chapter_preparation_notification_part_ready_left
        TtsChapterPreparationNotificationLine.PART_READY_LEFT_SHORT ->
            TranslationsR.string.tts_chapter_preparation_notification_part_ready_left_short
        TtsChapterPreparationNotificationLine.PART_READY_LEFT_HOURS ->
            TranslationsR.string.tts_chapter_preparation_notification_part_ready_left_hours
        TtsChapterPreparationNotificationLine.PARTS_READY ->
            TranslationsR.string.tts_chapter_preparation_notification_parts_ready
        TtsChapterPreparationNotificationLine.PARTS_READY_LEFT ->
            TranslationsR.string.tts_chapter_preparation_notification_parts_ready_left
        TtsChapterPreparationNotificationLine.PARTS_READY_LEFT_SHORT ->
            TranslationsR.string.tts_chapter_preparation_notification_parts_ready_left_short
        TtsChapterPreparationNotificationLine.PARTS_READY_LEFT_HOURS ->
            TranslationsR.string.tts_chapter_preparation_notification_parts_ready_left_hours
        TtsChapterPreparationNotificationLine.STARTING_AT ->
            TranslationsR.string.tts_chapter_preparation_notification_starting_at
        TtsChapterPreparationNotificationLine.FILLING_BEGINNING ->
            TranslationsR.string.tts_chapter_preparation_notification_filling
        TtsChapterPreparationNotificationLine.CANCELLING ->
            TranslationsR.string.tts_chapter_preparation_notification_cancelling
    }

    internal fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            context.getString(TranslationsR.string.tts_chapter_preparation_channel_name),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = context.getString(TranslationsR.string.tts_chapter_preparation_channel_description)
        }
        notifications.createNotificationChannel(channel)
    }
}

/** What the service does for each of its intents. */
/** RA-26: Cancel is [STOP_RUNNING_AND_HOLD], the queue's Stop, which holds charging-time preparation. */
internal enum class PreparationNotificationCommand { START, FINISH, STOP_RUNNING_AND_HOLD }

internal fun preparationNotificationCommand(action: String?): PreparationNotificationCommand? = when (action) {
    TtsChapterPreparationForegroundService.ACTION_PREPARE -> PreparationNotificationCommand.START
    TtsChapterPreparationForegroundService.ACTION_STOP -> PreparationNotificationCommand.FINISH
    TtsChapterPreparationForegroundService.ACTION_CANCEL -> PreparationNotificationCommand.STOP_RUNNING_AND_HOLD
    else -> null
}

/** Longer than any one sentence takes, even on the slowest phone; updates take it again. */
private const val PREPARATION_WAKE_LOCK_TIMEOUT_MS = 10 * 60_000L

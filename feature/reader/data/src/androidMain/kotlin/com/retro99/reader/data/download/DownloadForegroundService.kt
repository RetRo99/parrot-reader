package com.retro99.reader.data.download

import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.github.michaelbull.result.onFailure
import com.github.michaelbull.result.onSuccess
import com.retro99.analytics.api.Analytics
import com.retro99.analytics.api.DiagnosticContext
import com.retro99.base.result.log
import com.retro99.base.service.DataSyncForegroundService
import com.retro99.reader.data.source.EbookFileDownloader
import com.retro99.books.domain.model.BookType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.koin.android.ext.android.inject

/**
 * Foreground service for downloading ebooks.
 *
 * This service runs downloads in the foreground with a notification,
 * ensuring downloads continue even when the app is killed.
 */
class DownloadForegroundService : DataSyncForegroundService() {
    override val notificationId = NOTIFICATION_ID

    private val fileDownloader: EbookFileDownloader by inject()
    private val downloadStateHolder: DownloadStateHolder by inject()
    private val analytics: Analytics by inject()

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val activeJobs = mutableMapOf<String, Job>()
    private val activeDownloadTitles = mutableMapOf<String, String>()

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START_DOWNLOAD -> {
                val bookUuid = intent.getStringExtra(EXTRA_BOOK_UUID) ?: return START_NOT_STICKY
                val bookTypeValue =
                    intent.getStringExtra(EXTRA_BOOK_TYPE) ?: return START_NOT_STICKY
                val filePath = intent.getStringExtra(EXTRA_FILE_PATH) ?: return START_NOT_STICKY
                val bookTitle = intent.getStringExtra(EXTRA_BOOK_TITLE) ?: "Book"
                val serverId = intent.getStringExtra(EXTRA_SERVER_ID) ?: return START_NOT_STICKY
                val bookType = BookType.entries.find { it.value == bookTypeValue }
                    ?: return START_NOT_STICKY

                if (!startForegroundWithNotification(bookUuid, bookType, bookTitle)) return START_NOT_STICKY
                startDownload(bookUuid, bookType, filePath, bookTitle, serverId)
            }

            ACTION_CANCEL_DOWNLOAD -> {
                val bookUuid = intent.getStringExtra(EXTRA_BOOK_UUID) ?: return START_NOT_STICKY
                val bookTypeValue =
                    intent.getStringExtra(EXTRA_BOOK_TYPE) ?: return START_NOT_STICKY
                val bookType = BookType.entries.find { it.value == bookTypeValue }
                    ?: return START_NOT_STICKY

                cancelDownload(bookUuid, bookType)
            }
        }

        return START_NOT_STICKY
    }

    private fun startForegroundWithNotification(
        bookUuid: String,
        bookType: BookType,
        bookTitle: String,
    ): Boolean {
        val notification = createNotification(
            bookUuid = bookUuid,
            bookType = bookType,
            bookTitle = bookTitle,
            progress = 0,
        )
        return startForegroundDataSync(notification)
    }

    private fun startDownload(
        bookUuid: String,
        bookType: BookType,
        filePath: String,
        bookTitle: String,
        serverId: String,
    ) {
        val key = "$bookUuid:${bookType.value}"

        // Cancel existing job if any
        activeJobs[key]?.cancel()

        // Track the title for this download
        activeDownloadTitles[key] = bookTitle

        val job = serviceScope.launch {
            // Clear any previous cancellation state before starting new download
            downloadStateHolder.clearCancelledState(bookUuid, bookType)

            downloadStateHolder.updateProgress(bookUuid, bookType, null)

            fileDownloader.downloadEbookWithProgress(
                ebookFilePath = filePath,
                bookUuid = bookUuid,
                bookType = bookType,
                serverId = serverId,
                onProgress = { bytesDownloaded, totalBytes ->
                    val progress = if (totalBytes != null && totalBytes > 0) {
                        (bytesDownloaded.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
                    } else {
                        null
                    }
                    downloadStateHolder.updateProgress(bookUuid, bookType, progress)
                    updateNotification(
                        bookUuid = bookUuid,
                        bookType = bookType,
                        bookTitle = bookTitle,
                        progress = progress,
                    )
                },
            ).onSuccess {
                downloadStateHolder.markCached(bookUuid, bookType)
            }.onFailure { error ->
                error.log(
                    analytics,
                    DiagnosticContext(operation = "download_book", outcome = "failed"),
                )
                downloadStateHolder.markFailed(bookUuid, bookType, error)
            }

            activeJobs.remove(key)
            activeDownloadTitles.remove(key)
            stopSelfIfNoActiveDownloads()
        }

        activeJobs[key] = job
    }

    private fun cancelDownload(bookUuid: String, bookType: BookType) {
        val key = "$bookUuid:${bookType.value}"
        activeJobs[key]?.cancel()
        activeJobs.remove(key)
        activeDownloadTitles.remove(key)
        // Delete partial file to ensure isEbookCached returns false
        fileDownloader.deleteEbookCache(bookUuid, bookType)
        serviceScope.launch {
            downloadStateHolder.markIdle(bookUuid, bookType)
        }
        stopSelfIfNoActiveDownloads()
    }

    private fun stopSelfIfNoActiveDownloads() {
        if (activeJobs.isEmpty()) stopForegroundAndSelf()
    }

    private fun updateNotification(
        bookUuid: String,
        bookType: BookType,
        bookTitle: String,
        progress: Float?,
    ) {
        val key = "$bookUuid:${bookType.value}"
        // Don't update notification if download was cancelled
        if (!activeJobs.containsKey(key)) return

        val notification = createNotification(
            bookUuid = bookUuid,
            bookType = bookType,
            bookTitle = bookTitle,
            progress = ((progress ?: 0f) * 100).toInt(),
        )
        notifications.notify(NOTIFICATION_ID, notification)
    }

    private fun createNotification(
        bookUuid: String,
        bookType: BookType,
        bookTitle: String,
        progress: Int,
    ): Notification {
        val cancelIntent = createCancelIntent(this, bookUuid, bookType)
        val cancelPendingIntent = PendingIntent.getService(
            this,
            bookUuid.hashCode(),
            cancelIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Downloading: $bookTitle")
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setProgress(100, progress, progress == 0)
            .setOngoing(true)
            .setSilent(true)
            .addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                "Cancel",
                cancelPendingIntent,
            )
            .build()
    }

    private fun createNotificationChannel() =
        createChannel(CHANNEL_ID, "Book Downloads", "Shows download progress for books")

    /** The downloads stop as if cancelled, so none is left showing as running. */
    override fun onDataSyncTimeout() {
        activeJobs.keys.toList().forEach { key ->
            val typeValue = key.substringAfterLast(":")
            BookType.entries.find { it.value == typeValue }?.let { cancelDownload(key.substringBeforeLast(":"), it) }
        }
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL_ID = "book_downloads"
        private const val NOTIFICATION_ID = 2001

        const val ACTION_START_DOWNLOAD = "com.retro99.reader.START_DOWNLOAD"
        const val ACTION_CANCEL_DOWNLOAD = "com.retro99.reader.CANCEL_DOWNLOAD"
        const val EXTRA_BOOK_UUID = "book_uuid"
        const val EXTRA_BOOK_TYPE = "book_type"
        const val EXTRA_FILE_PATH = "file_path"
        const val EXTRA_BOOK_TITLE = "book_title"
        const val EXTRA_SERVER_ID = "server_id"

        fun createStartIntent(
            context: Context,
            bookUuid: String,
            bookType: BookType,
            filePath: String,
            bookTitle: String,
            serverId: String,
        ): Intent {
            return Intent(context, DownloadForegroundService::class.java).apply {
                action = ACTION_START_DOWNLOAD
                putExtra(EXTRA_BOOK_UUID, bookUuid)
                putExtra(EXTRA_BOOK_TYPE, bookType.value)
                putExtra(EXTRA_FILE_PATH, filePath)
                putExtra(EXTRA_BOOK_TITLE, bookTitle)
                putExtra(EXTRA_SERVER_ID, serverId)
            }
        }

        fun createCancelIntent(
            context: Context,
            bookUuid: String,
            bookType: BookType,
        ): Intent {
            return Intent(context, DownloadForegroundService::class.java).apply {
                action = ACTION_CANCEL_DOWNLOAD
                putExtra(EXTRA_BOOK_UUID, bookUuid)
                putExtra(EXTRA_BOOK_TYPE, bookType.value)
            }
        }
    }
}


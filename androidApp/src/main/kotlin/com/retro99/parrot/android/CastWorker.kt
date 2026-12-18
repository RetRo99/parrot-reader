package com.retro99.parrot.android

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.retro99.reader.ui.tts.CastController
import kotlinx.coroutines.CancellationException
import org.koin.core.component.KoinComponent
import org.koin.core.component.get

/**
 * Finishes Cast's analysis of a book (who speaks each quote) when the reader is closed or the app was killed. Chapters
 * that are done are not done again, so a retry carries on where the last run stopped. It shows a notification while it
 * works; where Android refuses that from the background it runs as a plain job.
 */
class CastWorker(appContext: Context, params: WorkerParameters) : CoroutineWorker(appContext, params), KoinComponent {

    override suspend fun doWork(): Result {
        val bookId = inputData.getString(KEY_BOOK_ID) ?: return Result.failure()
        val filePath = inputData.getString(KEY_FILE_PATH) ?: return Result.failure()
        try { setForeground(foregroundInfo()) } catch (cancelled: CancellationException) { throw cancelled } catch (refused: Exception) { Log.w(TAG, "No foreground notification", refused) }
        return try {
            if (get<CastController>().finish(bookId, filePath)) Result.success() else Result.failure()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Log.w(TAG, "Cast analysis failed", error)
            if (runAttemptCount < MAX_ATTEMPTS) Result.retry() else Result.failure()
        }
    }

    private fun foregroundInfo(): ForegroundInfo {
        val manager = applicationContext.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, applicationContext.getString(R.string.cast_channel_name), NotificationManager.IMPORTANCE_LOW),
        )
        val notification = NotificationCompat.Builder(applicationContext, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(applicationContext.getString(R.string.cast_notification_title))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
        return ForegroundInfo(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
    }

    companion object {
        private const val TAG = "CastWorker"
        private const val CHANNEL = "cast"
        private const val NOTIFICATION_ID = 4108
        private const val MAX_ATTEMPTS = 3
        const val KEY_BOOK_ID = "bookId"
        const val KEY_FILE_PATH = "filePath"

        fun workName(bookId: String) = "cast-$bookId"

        /** Starts the analysis, or leaves the one already queued or running alone. */
        fun enqueue(context: Context, bookId: String, filePath: String) {
            val request = OneTimeWorkRequestBuilder<CastWorker>()
                .setInputData(workDataOf(KEY_BOOK_ID to bookId, KEY_FILE_PATH to filePath))
                .build()
            WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(workName(bookId), ExistingWorkPolicy.KEEP, request)
        }
    }
}

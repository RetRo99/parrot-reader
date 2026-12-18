package com.retro99.parrot.android

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.retro99.sync.domain.SyncRequest
import com.retro99.sync.domain.SyncResult
import com.retro99.sync.domain.SyncTriggerReason
import com.retro99.sync.domain.SyncUrgency
import com.retro99.sync.domain.usecase.SyncNowUseCase
import kotlinx.coroutines.CancellationException
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

/** Recovers durable sync work after process death or deferred background execution. */
class SyncRecoveryWorker(
    appContext: Context,
    workerParams: WorkerParameters,
) : CoroutineWorker(appContext, workerParams), KoinComponent {
    private val syncNowUseCase: SyncNowUseCase by inject()

    override suspend fun doWork(): Result {
        return try {
            when (
                syncNowUseCase(
                    SyncRequest(
                        reason = SyncTriggerReason.RECOVERY,
                        urgency = SyncUrgency.ROUTINE,
                    ),
                )
            ) {
                is SyncResult.Failed, is SyncResult.Offline -> Result.retry()
                else -> Result.success()
            }
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: Exception) {
            Result.retry()
        }
    }
}

object SyncWorkScheduler {
    internal const val UNIQUE_WORK_NAME = "parrot-sync-recovery"
    internal const val UNIQUE_PERIODIC_WORK_NAME = "parrot-sync-recovery-periodic"
    private const val PERIODIC_INTERVAL_MINUTES = 30L
    private const val BACKOFF_SECONDS = 10L

    internal fun request() = oneTimeOnNetwork<SyncRecoveryWorker>(BACKOFF_SECONDS)

    internal fun periodicRequest() = periodicOnNetwork<SyncRecoveryWorker>(PERIODIC_INTERVAL_MINUTES, BACKOFF_SECONDS)

    fun enqueue(context: Context) = context.enqueueKept(UNIQUE_WORK_NAME, request())

    fun ensurePeriodic(context: Context) = context.enqueueKeptPeriodic(UNIQUE_PERIODIC_WORK_NAME, periodicRequest())
}

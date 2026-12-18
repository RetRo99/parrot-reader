package com.retro99.parrot.android

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.retro99.parrot.RecapTriggerBridge

/**
 * Sends due session recaps when the app is in the background. The runner
 * itself decides whether anything may be sent (consent, sign-in, backoff).
 */
class RecapWorker(
    appContext: Context,
    workerParams: WorkerParameters,
) : CoroutineWorker(appContext, workerParams) {
    override suspend fun doWork(): Result =
        if (RecapTriggerBridge.runPendingNow()) Result.success() else Result.retry()
}

object RecapWorkScheduler {
    internal const val UNIQUE_WORK_NAME = "parrot-recaps"
    internal const val UNIQUE_PERIODIC_WORK_NAME = "parrot-recaps-periodic"
    private const val PERIODIC_INTERVAL_MINUTES = 60L

    internal fun request() = oneTimeOnNetwork<RecapWorker>(backoffSeconds = 30)

    internal fun periodicRequest() = periodicOnNetwork<RecapWorker>(PERIODIC_INTERVAL_MINUTES)

    fun enqueue(context: Context) = context.enqueueKept(UNIQUE_WORK_NAME, request())

    fun ensurePeriodic(context: Context) = context.enqueueKeptPeriodic(UNIQUE_PERIODIC_WORK_NAME, periodicRequest())
}

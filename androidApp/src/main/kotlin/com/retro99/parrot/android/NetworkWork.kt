package com.retro99.parrot.android

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.ListenableWorker
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequest
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import java.util.concurrent.TimeUnit

/** Sync and recap work both wait for a network; each keeps one waiting copy of each kind (KEEP). */
internal val onNetwork: Constraints = Constraints.Builder()
    .setRequiredNetworkType(NetworkType.CONNECTED)
    .build()

internal inline fun <reified W : ListenableWorker> oneTimeOnNetwork(backoffSeconds: Long): OneTimeWorkRequest =
    OneTimeWorkRequestBuilder<W>()
        .setConstraints(onNetwork)
        .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, backoffSeconds, TimeUnit.SECONDS)
        .build()

/** [backoffSeconds] null keeps WorkManager's default backoff. */
internal inline fun <reified W : ListenableWorker> periodicOnNetwork(
    intervalMinutes: Long,
    backoffSeconds: Long? = null,
): PeriodicWorkRequest =
    PeriodicWorkRequestBuilder<W>(intervalMinutes, TimeUnit.MINUTES)
        .setConstraints(onNetwork)
        .apply { backoffSeconds?.let { setBackoffCriteria(BackoffPolicy.EXPONENTIAL, it, TimeUnit.SECONDS) } }
        .build()

internal fun Context.enqueueKept(name: String, request: OneTimeWorkRequest) {
    WorkManager.getInstance(applicationContext).enqueueUniqueWork(name, ExistingWorkPolicy.KEEP, request)
}

internal fun Context.enqueueKeptPeriodic(name: String, request: PeriodicWorkRequest) {
    WorkManager.getInstance(applicationContext)
        .enqueueUniquePeriodicWork(name, ExistingPeriodicWorkPolicy.KEEP, request)
}

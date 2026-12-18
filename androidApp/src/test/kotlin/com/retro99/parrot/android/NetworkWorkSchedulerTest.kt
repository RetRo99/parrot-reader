package com.retro99.parrot.android

import androidx.work.BackoffPolicy
import androidx.work.NetworkType
import androidx.work.WorkRequest
import kotlin.test.Test
import kotlin.test.assertEquals

/** J7 known vector: the sync and recap work keep their names, constraints, intervals and backoff. */
class NetworkWorkSchedulerTest {
    @Test
    fun `sync recovery work keeps its names and its numbers`() {
        assertEquals("parrot-sync-recovery", SyncWorkScheduler.UNIQUE_WORK_NAME)
        assertEquals("parrot-sync-recovery-periodic", SyncWorkScheduler.UNIQUE_PERIODIC_WORK_NAME)
        val once = SyncWorkScheduler.request().workSpec
        val periodic = SyncWorkScheduler.periodicRequest().workSpec

        assertEquals(SyncRecoveryWorker::class.java.name, once.workerClassName)
        assertEquals(SyncRecoveryWorker::class.java.name, periodic.workerClassName)
        assertEquals(NetworkType.CONNECTED, once.constraints.requiredNetworkType)
        assertEquals(NetworkType.CONNECTED, periodic.constraints.requiredNetworkType)
        assertEquals(BackoffPolicy.EXPONENTIAL, once.backoffPolicy)
        assertEquals(10_000L, once.backoffDelayDuration)
        assertEquals(BackoffPolicy.EXPONENTIAL, periodic.backoffPolicy)
        assertEquals(10_000L, periodic.backoffDelayDuration)
        assertEquals(30 * 60_000L, periodic.intervalDuration)
        assertEquals(0L, once.initialDelay)
    }

    @Test
    fun `recap work keeps its names and its numbers`() {
        assertEquals("parrot-recaps", RecapWorkScheduler.UNIQUE_WORK_NAME)
        assertEquals("parrot-recaps-periodic", RecapWorkScheduler.UNIQUE_PERIODIC_WORK_NAME)
        val once = RecapWorkScheduler.request().workSpec
        val periodic = RecapWorkScheduler.periodicRequest().workSpec

        assertEquals(RecapWorker::class.java.name, once.workerClassName)
        assertEquals(RecapWorker::class.java.name, periodic.workerClassName)
        assertEquals(NetworkType.CONNECTED, once.constraints.requiredNetworkType)
        assertEquals(NetworkType.CONNECTED, periodic.constraints.requiredNetworkType)
        assertEquals(BackoffPolicy.EXPONENTIAL, once.backoffPolicy)
        assertEquals(30_000L, once.backoffDelayDuration)
        // The periodic recap never set a backoff: WorkManager's default.
        assertEquals(BackoffPolicy.EXPONENTIAL, periodic.backoffPolicy)
        assertEquals(WorkRequest.DEFAULT_BACKOFF_DELAY_MILLIS, periodic.backoffDelayDuration)
        assertEquals(60 * 60_000L, periodic.intervalDuration)
    }

    @Test
    fun `own voice sync retry waits for a network and backs off like the other sync work`() {
        assertEquals("parrot-own-voice-sync", OwnVoiceSyncWorkScheduler.UNIQUE_WORK_NAME)
        val once = OwnVoiceSyncWorkScheduler.request().workSpec
        assertEquals(OwnVoiceSyncWorker::class.java.name, once.workerClassName)
        assertEquals(NetworkType.CONNECTED, once.constraints.requiredNetworkType)
        assertEquals(BackoffPolicy.EXPONENTIAL, once.backoffPolicy)
        assertEquals(30_000L, once.backoffDelayDuration)
        assertEquals(0L, once.initialDelay)
    }
}

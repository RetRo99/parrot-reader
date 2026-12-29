package com.retro99.books.domain.copy

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** R1 step 4: a copy that cannot fit in Parrot Cloud fails before anything is downloaded. */
class CopyJobQuotaTest {
    private val world = CopyJobWorld()

    private fun TestScope.copyJobs() =
        world.copyJobs(CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler)))

    private suspend fun TestScope.copy(request: CopyRequest): CopyJob {
        val start = copyJobs().start(request) as CopyStart.Started
        advanceUntilIdle()
        return world.jobs.get(start.jobId)!!
    }

    @Test
    fun aBookLargerThanTheFreeSpaceFailsBeforeDownloading() = runTest {
        world.usage.available = 200L * 1024 * 1024
        val job = copy(request(sizeBytes = 200L * 1024 * 1024 + 1))

        assertEquals(CopyJobState.Failed, job.state)
        assertEquals(CopyJobFailure.OutOfParrotCloudSpace, job.failure)
        assertEquals(listOf("limit_reached"), world.analytics.events.map { it.name })
        assertEquals("cloud_storage", world.analytics.events.single().parameters["limit_type"])
        assertEquals(listOf(CopyJobState.Queued, CopyJobState.Failed), world.jobs.history[job.jobId].orEmpty().toList())
        assertTrue(world.calls.isEmpty(), "nothing fetched, imported or linked")
    }

    @Test
    fun aBookThatFitsIsCopied() = runTest {
        world.usage.available = 1_000
        val job = copy(request(sizeBytes = 1_000))

        assertEquals(CopyJobState.Done, job.state)
        assertEquals(1, world.usage.reads)
    }

    @Test
    fun anUnknownSizeIsCheckedOnTheDownloadedFileBeforeImporting() = runTest {
        world.usage.available = 500
        world.fetcher.size = 501
        val job = copy(request(sizeBytes = null))

        assertEquals(CopyJobFailure.OutOfParrotCloudSpace, job.failure)
        assertTrue(world.calls.none { call -> call.startsWith("import:") })
    }

    @Test
    fun unreadableStorageUsageFailsWithoutDownloading() = runTest {
        world.usage.unreachable = true
        val job = copy(request())

        assertEquals(CopyJobFailure.ParrotCloudUnreachable, job.failure)
        assertTrue(world.calls.isEmpty())
    }
}

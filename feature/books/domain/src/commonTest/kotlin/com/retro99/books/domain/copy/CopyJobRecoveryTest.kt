package com.retro99.books.domain.copy

import com.retro99.books.domain.model.links.CopyKey
import com.retro99.books.domain.model.links.CopySource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** R1 step 2: a copy the app left half-done carries on at the next start. */
class CopyJobRecoveryTest {
    private val world = CopyJobWorld()

    private fun TestScope.copyJobs() =
        world.copyJobs(CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler)))

    /** A row as the previous app process left it. */
    private suspend fun leftBehind(state: CopyJobState, downloadedBytes: Long? = null): CopyJob {
        val job = CopyJob(
            jobId = "j1",
            request = request(),
            state = state,
            stagingPath = "/staging/j1.epub",
            downloadedBytes = downloadedBytes,
            createdAt = "2026-10-16T08:00:00Z",
            updatedAt = "2026-10-16T08:00:00Z",
        )
        world.jobs.save(job)
        return job
    }

    @Test
    fun anInterruptedDownloadIsDownloadedAgain() = runTest {
        leftBehind(CopyJobState.Downloading)
        world.fetcher.files["/staging/j1.epub"] = 300 // the partial file

        copyJobs().recoverOnStart()
        advanceUntilIdle()

        assertEquals(CopyJobState.Done, world.jobs.get("j1")?.state)
        assertEquals(
            listOf("settle", "fetch:storyteller:st-uuid-1", "import:/staging/j1.epub"),
            world.calls.take(3),
        )
    }

    @Test
    fun aFinishedDownloadIsImportedWithoutDownloadingAgain() = runTest {
        leftBehind(CopyJobState.Importing, downloadedBytes = 1_000)
        world.fetcher.files["/staging/j1.epub"] = 1_000

        copyJobs().recoverOnStart()
        advanceUntilIdle()

        assertEquals(CopyJobState.Done, world.jobs.get("j1")?.state)
        assertEquals(0, world.calls.count { call -> call.startsWith("fetch:") })
    }

    @Test
    fun anImportThatHadAlreadyMovedTheFileFindsTheSameBookAgain() = runTest {
        leftBehind(CopyJobState.Importing, downloadedBytes = 1_000)
        world.importer.booksByBytes[1_000] = "library-book-from-before"

        copyJobs().recoverOnStart()
        advanceUntilIdle()

        val job = world.jobs.get("j1")
        assertEquals(CopyJobState.Done, job?.state)
        assertEquals(CopyKey(CopySource.Library, "library-book-from-before"), job?.targetKey)
        assertEquals(1, world.importer.booksByBytes.size)
    }

    @Test
    fun finishedCopiesAreLeftAlone() = runTest {
        CopyJobState.entries.filter { state -> state.isFinished }.forEach { state ->
            world.jobs.save(
                CopyJob(
                    jobId = state.name, request = request(), state = state,
                    createdAt = "2026-10-16T08:00:00Z", updatedAt = "2026-10-16T08:00:00Z",
                ),
            )
        }

        copyJobs().recoverOnStart()
        advanceUntilIdle()

        assertEquals(listOf("settle"), world.calls)
    }
}

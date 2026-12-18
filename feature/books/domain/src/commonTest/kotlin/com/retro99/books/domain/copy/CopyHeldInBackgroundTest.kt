package com.retro99.books.domain.copy

import com.retro99.books.domain.model.links.CopyKey
import com.retro99.books.domain.model.links.CopySource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * R2c fix round B1: no copy runs in a process Android started in the background, where Android
 * freezes it. The jobs are left as they are and start when Parrot comes to the front.
 */
class CopyHeldInBackgroundTest {
    private val st = StorytellerWorld()
    private val queue get() = st.world.queue
    private val keepAlive get() = st.world.keepAlive
    private val staged = "/staging/copy_job-1.epub"

    private fun TestScope.scope() = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))

    private suspend fun leftUploading() = st.jobs.save(
        CopyJob(
            jobId = "job-1",
            request = storytellerRequest(source = ABS_SOURCE),
            state = CopyJobState.Uploading,
            stagingPath = staged,
            downloadedBytes = 100L,
            targetKey = CopyKey(CopySource.Storyteller, "new-uuid"),
            uploadUrl = "url-stored",
            uploadedBytes = 50L,
            createdAt = "t",
            updatedAt = "t",
        ),
    ).also { st.fetcher.files[staged] = 100 }

    @Test
    fun theResumeAtStartInAProcessNotInFrontStartsNoCopyAndAsksForNoKeepAlive() = runTest {
        queue.setInFront(false)
        leftUploading()
        val jobs = st.storytellerJobs(scope())

        jobs.recoverOnStart()
        advanceUntilIdle()

        assertEquals(0, keepAlive.starts, "no keep-alive asked from the background")
        assertEquals(emptyList(), st.uploader.sent, "no upload from the background")
        val job = st.jobs.get("job-1")
        assertEquals(CopyJobState.Uploading, job?.state, "the job is left as it was")
        assertEquals("url-stored", job?.uploadUrl)
        assertTrue(queue.pending.value.isEmpty())
    }

    @Test
    fun theHeldJobsStartOnceParrotComesToTheFront() = runTest {
        queue.setInFront(false)
        leftUploading()
        val jobs = st.storytellerJobs(scope())
        jobs.recoverOnStart()
        advanceUntilIdle()
        assertEquals(emptyList(), st.uploader.sent, "nothing before Parrot is in front")

        queue.setInFront(true)
        advanceUntilIdle()

        assertEquals(1, keepAlive.starts, "asked once Parrot is in front")
        assertEquals("url-stored", st.uploader.sent.single().resumeUrl, "goes on from the stored address")
        assertEquals(CopyJobState.Done, st.jobs.get("job-1")?.state)
        assertTrue(queue.pending.value.isEmpty())
    }

    @Test
    fun aRefusedKeepAliveStartLeavesTheJobQueuedNotFailed() = runTest {
        st.libraryFiles.files["lib-1/ebook"] = "/library/lib-1_ebook.epub"
        keepAlive.refuses = true
        val jobs = st.storytellerJobs(scope())

        val started = jobs.start(storytellerRequest()) as CopyStart.Started
        advanceUntilIdle()

        assertEquals(CopyJobState.Queued, st.jobs.get(started.jobId)?.state, "left queued, not Failed")
        assertEquals(emptyList(), st.uploader.sent, "no upload without the keep-alive")
        assertTrue(queue.pending.value.isEmpty())

        // Parrot comes to the front again, and Android takes the start this time.
        keepAlive.refuses = false
        queue.setInFront(false)
        queue.setInFront(true)
        advanceUntilIdle()

        assertEquals(CopyJobState.Done, st.jobs.get(started.jobId)?.state)
        assertEquals(1, st.uploader.sent.size)
    }

    @Test
    fun aHeldRecoveredUploadingJobIsReportedHeldUntilItStarts() = runTest {
        queue.setInFront(false)
        leftUploading()
        val jobs = st.storytellerJobs(scope())
        jobs.recoverOnStart()
        advanceUntilIdle()

        // E2: the row of a held job says "Waiting to copy", whatever its stored state.
        assertEquals(setOf("job-1"), queue.held.first(), "held, so its row waits")
        assertEquals(CopyJobState.Uploading, st.jobs.get("job-1")?.state)

        queue.setInFront(true)
        advanceUntilIdle()

        assertEquals(emptySet(), queue.held.first(), "no longer held once it started")
        assertEquals(CopyJobState.Done, st.jobs.get("job-1")?.state)
    }

    @Test
    fun aRefusedStartWhileInFrontHoldsTheJobUntilParrotIsNextInFront() = runTest {
        st.libraryFiles.files["lib-1/ebook"] = "/library/lib-1_ebook.epub"
        keepAlive.refuses = true
        val jobs = st.storytellerJobs(scope())

        val started = jobs.start(storytellerRequest()) as CopyStart.Started
        advanceUntilIdle()

        // E3: refused with Parrot in front, the job is held (its row waits) and not Failed.
        assertEquals(setOf(started.jobId), queue.held.first(), "held after the refused start")
        assertEquals(CopyJobState.Queued, st.jobs.get(started.jobId)?.state)
        assertEquals(emptyList(), st.uploader.sent)

        keepAlive.refuses = false
        queue.setInFront(false)
        queue.setInFront(true)
        advanceUntilIdle()

        assertEquals(2, keepAlive.starts, "asked again when Parrot came to the front")
        assertEquals(CopyJobState.Done, st.jobs.get(started.jobId)?.state)
        assertEquals(emptySet(), queue.held.first())
    }
}

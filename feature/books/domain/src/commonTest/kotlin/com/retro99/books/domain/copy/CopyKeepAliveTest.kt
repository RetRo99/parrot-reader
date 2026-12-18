package com.retro99.books.domain.copy

import com.retro99.books.domain.model.links.CopyKey
import com.retro99.books.domain.model.links.CopySource
import com.retro99.server.api.StorytellerUploadFailure
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * R2c F1: the queue asks the platform to keep Parrot running while a copy is queued or running,
 * and lets go when it is empty: after Done, Failed, Cancelled and at sign-out.
 */
class CopyKeepAliveTest {
    private val st = StorytellerWorld()
    private val queue get() = st.world.queue
    private val keepAlive get() = st.world.keepAlive

    private fun TestScope.scope() = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))

    /** Every change of "is anything pending", from the start. */
    private fun TestScope.holding(): List<Boolean> = mutableListOf<Boolean>().also { seen ->
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            queue.pending.map { pending -> pending.isNotEmpty() }.collect { held -> if (seen.lastOrNull() != held) seen += held }
        }
    }

    private suspend fun TestScope.startHeldCopy(jobs: StorytellerCopyJobs): String {
        st.libraryFiles.files["lib-1/ebook"] = "/library/lib-1_ebook.epub"
        st.uploader.gate = CompletableDeferred()
        val started = jobs.start(storytellerRequest()) as CopyStart.Started
        runCurrent()
        assertEquals(1, keepAlive.starts, "asked once when the copy was queued")
        assertEquals(1, queue.pending.value.size)
        return started.jobId
    }

    @Test
    fun aQueuedCopyAsksToKeepRunningAndLetsGoWhenDone() = runTest {
        val held = holding()
        val jobs = st.storytellerJobs(scope())
        val jobId = startHeldCopy(jobs)

        st.uploader.gate!!.complete(Unit)
        advanceUntilIdle()

        assertEquals(CopyJobState.Done, st.jobs.get(jobId)?.state)
        assertTrue(queue.pending.value.isEmpty())
        assertEquals(listOf(false, true, false), held)
    }

    @Test
    fun aFailedCopyLetsGo() = runTest {
        val jobs = st.storytellerJobs(scope())
        st.uploader.failure = StorytellerUploadFailure.Offline
        val jobId = startHeldCopy(jobs)

        st.uploader.gate!!.complete(Unit)
        advanceUntilIdle()

        assertEquals(CopyJobState.Failed, st.jobs.get(jobId)?.state)
        assertTrue(queue.pending.value.isEmpty())
    }

    @Test
    fun aCancelledCopyLetsGo() = runTest {
        val jobs = st.storytellerJobs(scope())
        val jobId = startHeldCopy(jobs)

        jobs.cancel(jobId)
        advanceUntilIdle()

        assertEquals(CopyJobState.Cancelled, st.jobs.get(jobId)?.state)
        assertTrue(queue.pending.value.isEmpty())
    }

    @Test
    fun signOutLetsGo() = runTest {
        val jobs = st.storytellerJobs(scope())
        startHeldCopy(jobs)

        jobs.clearAll()
        advanceUntilIdle()

        assertTrue(queue.pending.value.isEmpty())
    }

    @Test
    fun copiesQueuedBehindEachOtherAskOnceAndHoldUntilTheLastEnds() = runTest {
        val held = holding()
        val storyteller = st.storytellerJobs(scope())
        startHeldCopy(storyteller)
        val parrotCloud = st.world.copyJobs(scope()).start(request()) as CopyStart.Started
        runCurrent()
        assertEquals(2, queue.pending.value.size)

        st.uploader.gate!!.complete(Unit)
        advanceUntilIdle()

        assertEquals(CopyJobState.Done, st.jobs.get(parrotCloud.jobId)?.state)
        assertEquals(1, keepAlive.starts, "not stopped and started again between the two")
        assertEquals(listOf(false, true, false), held)
    }

    @Test
    fun tryAgainAsksAgain() = runTest {
        val jobs = st.storytellerJobs(scope())
        st.uploader.failure = StorytellerUploadFailure.Offline
        val jobId = startHeldCopy(jobs)
        st.uploader.gate!!.complete(Unit)
        advanceUntilIdle()

        st.uploader.failure = null
        jobs.retry(jobId)
        runCurrent()
        assertEquals(2, keepAlive.starts)
        advanceUntilIdle()

        assertEquals(CopyJobState.Done, st.jobs.get(jobId)?.state)
        assertTrue(queue.pending.value.isEmpty())
    }

    @Test
    fun theResumeAtAppStartAsksAndLetsGo() = runTest {
        st.jobs.save(
            CopyJob(
                jobId = "left",
                request = storytellerRequest(),
                state = CopyJobState.Queued,
                targetKey = CopyKey(CopySource.Storyteller, "new-uuid"),
                createdAt = "t",
                updatedAt = "t",
            ),
        )
        st.libraryFiles.files["lib-1/ebook"] = "/library/lib-1_ebook.epub"
        val jobs = st.storytellerJobs(scope())

        jobs.recoverOnStart()
        assertEquals(1, keepAlive.starts)
        advanceUntilIdle()

        assertEquals(CopyJobState.Done, st.jobs.get("left")?.state)
        assertTrue(queue.pending.value.isEmpty())
    }

    @Test
    fun aCopyIntoParrotCloudAsksAndLetsGo() = runTest {
        val jobs = st.world.copyJobs(scope())

        jobs.start(request())
        assertEquals(1, keepAlive.starts)
        advanceUntilIdle()

        assertTrue(queue.pending.value.isEmpty())
    }
}

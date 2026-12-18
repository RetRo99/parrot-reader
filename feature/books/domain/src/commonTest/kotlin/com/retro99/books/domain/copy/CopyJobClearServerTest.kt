package com.retro99.books.domain.copy

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/** Signing out of one server stops and removes the copies that use it, and only those (R11 left this). */
class CopyJobClearServerTest {
    private val st = StorytellerWorld()

    private fun TestScope.scope() = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))

    /** A copy from Audiobookshelf to `st-server`, held in its upload, and a library copy to `st-other` queued behind it. */
    private suspend fun TestScope.twoCopies(jobs: StorytellerCopyJobs): Pair<String, String> {
        st.uploader.gate = CompletableDeferred()
        st.libraryFiles.files["lib-1/ebook"] = "/library/lib-1_ebook.epub"
        val running = (jobs.start(storytellerRequest(ABS_SOURCE)) as CopyStart.Started).jobId
        val other = (jobs.start(storytellerRequest().copy(targetServerId = "st-other")) as CopyStart.Started).jobId
        advanceUntilIdle()
        assertEquals(CopyJobState.Uploading, st.jobs.get(running)?.state)
        return running to other
    }

    @Test
    fun `signing out of the target server stops its copy and removes it with its staged file`() = runTest {
        val jobs = st.storytellerJobs(scope())
        val (running, other) = twoCopies(jobs)
        val staged = st.jobs.get(running)?.stagingPath!!

        jobs.clearServer("st-server")
        st.uploader.gate!!.complete(Unit)
        advanceUntilIdle()

        assertEquals(listOf(other), jobs.observeJobs().first().map { job -> job.jobId })
        assertEquals(CopyJobState.Done, st.jobs.get(other)?.state, "the other server's copy goes on")
        assertFalse(st.fetcher.exists(staged))
    }

    @Test
    fun `signing out of the source server removes the copy that reads from it`() = runTest {
        val jobs = st.storytellerJobs(scope())
        val (running, other) = twoCopies(jobs)

        jobs.clearServer("abs-server")
        st.uploader.gate!!.complete(Unit)
        advanceUntilIdle()

        assertEquals(null, st.jobs.get(running))
        assertEquals(CopyJobState.Done, st.jobs.get(other)?.state)
    }

    @Test
    fun `signing out of a server no copy uses changes nothing`() = runTest {
        val jobs = st.storytellerJobs(scope())
        val (running, other) = twoCopies(jobs)

        jobs.clearServer("somewhere-else")
        st.uploader.gate!!.complete(Unit)
        advanceUntilIdle()

        assertEquals(setOf(running, other), jobs.observeJobs().first().map { job -> job.jobId }.toSet())
    }
}

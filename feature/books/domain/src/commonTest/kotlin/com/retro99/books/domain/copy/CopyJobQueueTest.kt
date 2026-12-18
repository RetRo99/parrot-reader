package com.retro99.books.domain.copy

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** R2 step 6: one copy runs at a time, whichever server it goes to. */
class CopyJobQueueTest {
    private val st = StorytellerWorld()

    private fun TestScope.scope() = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))

    @Test
    fun aCopyToStorytellerWaitsWhileACopyIntoParrotCloudRuns() = runTest {
        st.world.fetcher.gate = CompletableDeferred()
        st.libraryFiles.files["lib-1/ebook"] = "/library/lib-1_ebook.epub"
        val parrotCloud = st.world.copyJobs(scope()).start(request()) as CopyStart.Started
        runCurrent()
        val storyteller = st.storytellerJobs(scope()).start(storytellerRequest()) as CopyStart.Started
        runCurrent()

        assertEquals(CopyJobState.Downloading, st.jobs.get(parrotCloud.jobId)?.state)
        assertEquals(CopyJobState.Queued, st.jobs.get(storyteller.jobId)?.state)
        assertTrue(st.uploader.sent.isEmpty())

        st.world.fetcher.gate!!.complete(Unit)
        advanceUntilIdle()

        assertEquals(CopyJobState.Done, st.jobs.get(storyteller.jobId)?.state)
        val parrotCloudFetchAt = st.calls.indexOf("fetch:${STORYTELLER_SOURCE.value}")
        assertTrue(parrotCloudFetchAt < st.calls.indexOf("upload:/library/lib-1_ebook.epub"))
    }

    @Test
    fun aCopyIntoParrotCloudWaitsWhileACopyToStorytellerRuns() = runTest {
        st.uploader.gate = CompletableDeferred()
        st.libraryFiles.files["lib-1/ebook"] = "/library/lib-1_ebook.epub"
        val storyteller = st.storytellerJobs(scope()).start(storytellerRequest()) as CopyStart.Started
        runCurrent()
        val parrotCloud = st.world.copyJobs(scope()).start(request()) as CopyStart.Started
        runCurrent()

        assertEquals(CopyJobState.Uploading, st.jobs.get(storyteller.jobId)?.state)
        assertEquals(CopyJobState.Queued, st.jobs.get(parrotCloud.jobId)?.state)
        assertTrue(st.calls.none { call -> call == "fetch:${STORYTELLER_SOURCE.value}" })

        st.uploader.gate!!.complete(Unit)
        advanceUntilIdle()

        assertEquals(CopyJobState.Done, st.jobs.get(storyteller.jobId)?.state)
        assertTrue("fetch:${STORYTELLER_SOURCE.value}" in st.calls)
    }
}

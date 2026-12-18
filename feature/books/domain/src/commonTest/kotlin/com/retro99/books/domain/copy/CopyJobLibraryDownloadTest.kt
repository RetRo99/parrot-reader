package com.retro99.books.domain.copy

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** A copy of a book only in Parrot Cloud downloads it first, and never waits forever for that download (H1). */
class CopyJobLibraryDownloadTest {
    private val abs = AudiobookshelfWorld()
    private val st get() = abs.st

    private fun TestScope.scope() = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))

    @Test
    fun `an Audiobookshelf copy whose download row vanishes fails instead of hanging`() = runTest {
        st.cloud.vanishes = true
        val jobs = abs.absJobs(this, scope())
        val jobId = (jobs.start(absRequest()) as CopyStart.Started).jobId
        advanceUntilIdle()

        val job = abs.jobs.get(jobId)
        assertEquals(CopyJobState.Failed, job?.state)
        assertEquals(CopyJobFailure.FileMissing, job?.failure)
    }

    @Test
    fun `a Storyteller copy whose download row vanishes fails instead of hanging`() = runTest {
        st.cloud.vanishes = true
        val jobs = st.storytellerJobs(scope())
        val jobId = (jobs.start(storytellerRequest()) as CopyStart.Started).jobId
        advanceUntilIdle()

        val job = st.jobs.get(jobId)
        assertEquals(CopyJobState.Failed, job?.state)
        assertEquals(CopyJobFailure.FileMissing, job?.failure)
    }

    @Test
    fun `an Audiobookshelf copy uploads the file Parrot Cloud downloaded`() = runTest {
        val jobs = abs.absJobs(this, scope())
        jobs.start(absRequest())
        advanceUntilIdle()

        assertEquals("/library/lib-1_ebook.epub", abs.uploader.sent.single().file.path)
    }

    @Test
    fun `a failed Parrot Cloud download fails the copy`() = runTest {
        st.cloud.fails = true
        val jobs = st.storytellerJobs(scope())
        val jobId = (jobs.start(storytellerRequest()) as CopyStart.Started).jobId
        advanceUntilIdle()

        assertEquals(CopyJobFailure.DownloadFailed, st.jobs.get(jobId)?.failure)
    }
}

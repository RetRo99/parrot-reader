package com.retro99.books.domain.copy

import com.retro99.books.domain.model.links.CopyKey
import com.retro99.books.domain.model.links.CopySource
import com.retro99.server.api.StorytellerUploadFailure
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * R2c fix round 2: the book check runs only when every byte may have reached Storyteller and ends
 * within about a minute (E4); before an upload, only a definite 404 lets it go on (E5); and only
 * the server's own answer counts, never a cached copy (E6). The fake file is 100 bytes, 50 a request.
 */
class StorytellerCopyBookCheckBoundsTest {
    private val st = StorytellerWorld()
    private val books get() = st.repositories

    init {
        st.uploader.chunk = 50
    }

    private fun TestScope.scope() = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))

    private suspend fun failedWithStoredUpload(uploadedBytes: Long) {
        st.jobs.save(
            CopyJob(
                jobId = "job-1",
                request = storytellerRequest(),
                state = CopyJobState.Failed,
                failure = CopyJobFailure.ServerOffline,
                targetKey = CopyKey(CopySource.Storyteller, "new-uuid"),
                uploadUrl = "url-stored",
                uploadedBytes = uploadedBytes,
                createdAt = "t",
                updatedAt = "t",
            ),
        )
        st.libraryFiles.files["lib-1/ebook"] = "/library/lib-1_ebook.epub"
    }

    // E4

    @Test
    fun aNetworkDropAt30PercentFailsAtOnceWithNoBookCheck() = runTest {
        st.libraryFiles.files["lib-1/ebook"] = "/library/lib-1_ebook.epub"
        st.uploader.failure = StorytellerUploadFailure.Offline
        st.uploader.confirmedBeforeFailure = 30
        val jobs = st.storytellerJobs(scope())

        val started = jobs.start(storytellerRequest()) as CopyStart.Started
        advanceUntilIdle()

        val job = st.jobs.get(started.jobId)
        assertEquals(CopyJobState.Failed, job?.state)
        assertEquals(CopyJobFailure.ServerOffline, job?.failure)
        assertEquals(emptyList(), books.asked, "no book check: 70 bytes were never sent")
        assertTrue(currentTime < 1_000L, "fails at once, took $currentTime ms")
    }

    @Test
    fun aLastPatchTimeoutGivesUpAfterAboutAMinuteEvenWhenEachAskHangs() = runTest {
        st.libraryFiles.files["lib-1/ebook"] = "/library/lib-1_ebook.epub"
        st.uploader.failure = StorytellerUploadFailure.Offline
        books.hangs = true
        val jobs = st.storytellerJobs(scope())

        val started = jobs.start(storytellerRequest()) as CopyStart.Started
        advanceUntilIdle()

        val job = st.jobs.get(started.jobId)
        assertEquals(CopyJobState.Failed, job?.state)
        assertEquals(CopyJobFailure.ServerOffline, job?.failure)
        assertTrue(currentTime in 55_000L..65_000L, "about a minute in all, asks included, took $currentTime ms")
        assertTrue(st.world.queue.pending.value.isEmpty(), "the queue is free again")
    }

    // E5

    @Test
    fun tryAgainWithAStoredUploadAndStorytellerNotAnsweringFailsWithNoUpload() = runTest {
        failedWithStoredUpload(uploadedBytes = 50)
        books.unreachable = true
        val jobs = st.storytellerJobs(scope())

        jobs.retry("job-1")
        advanceUntilIdle()

        val job = st.jobs.get("job-1")
        assertEquals(0, st.uploader.sent.size, "no upload when Storyteller can't say whether the book is there")
        assertEquals(CopyJobState.Failed, job?.state)
        assertEquals(CopyJobFailure.ServerOffline, job?.failure)
        assertEquals("url-stored", job?.uploadUrl, "the stored upload is kept for the next Try again")
    }

    @Test
    fun tryAgainWithAStoredUploadAndADefinite404UploadsAgain() = runTest {
        failedWithStoredUpload(uploadedBytes = 50)
        val jobs = st.storytellerJobs(scope())

        jobs.retry("job-1")
        advanceUntilIdle()

        assertEquals("url-stored", st.uploader.sent.single().resumeUrl, "the upload goes on")
        assertEquals(CopyJobState.Done, st.jobs.get("job-1")?.state)
    }

    @Test
    fun aResumeFromTheMiddleOfTheFileUploadsWithNoCheck() = runTest {
        failedWithStoredUpload(uploadedBytes = 10)
        val jobs = st.storytellerJobs(scope())

        jobs.retry("job-1")
        advanceUntilIdle()

        assertEquals(emptyList(), books.asked, "no book check: 90 bytes were never sent")
        assertEquals("url-stored", st.uploader.sent.single().resumeUrl)
        assertEquals(CopyJobState.Done, st.jobs.get("job-1")?.state)
    }

    // E6

    @Test
    fun aCachedBookTheServerAnswers404ForIsNotFound() = runTest {
        failedWithStoredUpload(uploadedBytes = 50)
        // The device cached the book; it was deleted on Storyteller since.
        books.cached += "new-uuid"
        val jobs = st.storytellerJobs(scope())

        jobs.retry("job-1")
        advanceUntilIdle()

        assertEquals(1, st.uploader.sent.size, "the server has no such book: the upload goes on")
        assertEquals(CopyJobState.Done, st.jobs.get("job-1")?.state)
    }
}

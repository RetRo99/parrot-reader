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
 * R2c fix round B2: Parrot chose the book's uuid, so after a last PATCH that timed out it asks
 * Storyteller whether the book is there, and one job never makes a second book.
 */
class StorytellerCopyBookCheckTest {
    private val st = StorytellerWorld()
    private val books get() = st.repositories

    private fun TestScope.scope() = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))

    private fun linked(target: String) =
        st.links.links.value.any { link -> LIBRARY_SOURCE in link.members && CopyKey(CopySource.Storyteller, target) in link.members }

    @Test
    fun aLastPatchTimeoutWithTheBookPresentEndsDoneAndLinked() = runTest {
        st.libraryFiles.files["lib-1/ebook"] = "/library/lib-1_ebook.epub"
        st.uploader.failure = StorytellerUploadFailure.Offline
        st.uploader.chunk = 50 // the 50 bytes left were the last PATCH
        val jobs = st.storytellerJobs(scope())

        val started = jobs.start(storytellerRequest()) as CopyStart.Started
        val uuid = st.jobs.get(started.jobId)!!.targetKey!!.id
        // Storyteller makes the book a moment after the timeout: the first answers are 404.
        books.books += uuid
        books.missingAnswers = 2
        advanceUntilIdle()

        val job = st.jobs.get(started.jobId)
        assertEquals(CopyJobState.Done, job?.state, "the book is there: Done, not ${job?.failure}")
        assertTrue(linked(uuid), "linked to the book Storyteller made")
        assertEquals(1, st.uploader.sent.size)
        assertEquals(3, books.asked.size, "asked until the book was there")
    }

    @Test
    fun aLastPatchTimeoutWithNoBookEndsFailedAsToday() = runTest {
        st.libraryFiles.files["lib-1/ebook"] = "/library/lib-1_ebook.epub"
        st.uploader.failure = StorytellerUploadFailure.Offline
        st.uploader.chunk = 50 // the 50 bytes left were the last PATCH
        val jobs = st.storytellerJobs(scope())

        val started = jobs.start(storytellerRequest()) as CopyStart.Started
        val uuid = st.jobs.get(started.jobId)!!.targetKey!!.id
        advanceUntilIdle()

        val job = st.jobs.get(started.jobId)
        assertEquals(CopyJobState.Failed, job?.state)
        assertEquals(CopyJobFailure.ServerOffline, job?.failure)
        assertEquals(List(7) { uuid }, books.asked, "asked at once and then with backoff")
        assertTrue(currentTime in 59_000L..70_000L, "for about a minute, took $currentTime ms")
        assertTrue(st.links.links.value.isEmpty())
    }

    @Test
    fun tryAgainOnAJobWhoseBookExistsLinksAndEndsDoneWithNoUpload() = runTest {
        st.jobs.save(
            CopyJob(
                jobId = "job-1",
                request = storytellerRequest(),
                state = CopyJobState.Failed,
                failure = CopyJobFailure.ServerOffline,
                targetKey = CopyKey(CopySource.Storyteller, "new-uuid"),
                uploadUrl = "url-stored",
                uploadedBytes = 50L,
                createdAt = "t",
                updatedAt = "t",
            ),
        )
        st.libraryFiles.files["lib-1/ebook"] = "/library/lib-1_ebook.epub"
        books.books += "new-uuid"
        st.uploader.chunk = 50 // the stored upload had sent every byte
        val jobs = st.storytellerJobs(scope())

        jobs.retry("job-1")
        advanceUntilIdle()

        assertEquals(CopyJobState.Done, st.jobs.get("job-1")?.state)
        assertTrue(linked("new-uuid"))
        assertEquals(0, st.uploader.sent.size, "no upload request: the book is there")
    }
}

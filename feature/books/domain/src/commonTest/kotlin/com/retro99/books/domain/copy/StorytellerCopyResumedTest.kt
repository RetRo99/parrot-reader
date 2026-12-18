package com.retro99.books.domain.copy

import com.retro99.books.domain.model.links.CopyKey
import com.retro99.books.domain.model.links.CopySource
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** R2b: "Picked up where it stopped" (N55) is shown for an upload that went on from a stored tus address. */
class StorytellerCopyResumedTest {
    private val st = StorytellerWorld()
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
    )

    @Test
    fun anUploadThatGoesOnFromItsStoredAddressIsMarkedPickedUp() = runTest {
        leftUploading()
        st.fetcher.files[staged] = 100
        val jobs = st.storytellerJobs(scope())

        jobs.recoverOnStart()
        advanceUntilIdle()

        assertEquals(setOf("job-1"), jobs.observeResumed().first())
    }

    @Test
    fun anUploadThatStartsAfreshIsNotMarked() = runTest {
        leftUploading()
        val jobs = st.storytellerJobs(scope())

        jobs.recoverOnStart()
        advanceUntilIdle()

        assertEquals(emptySet(), jobs.observeResumed().first())
    }

    @Test
    fun aStoredAddressTheServerNoLongerHasIsNotMarkedAndIsReplacedUnderTheSameBookUuid() = runTest {
        leftUploading()
        st.fetcher.files[staged] = 100
        st.uploader.gone += "url-stored"
        st.uploader.gate = CompletableDeferred()
        val jobs = st.storytellerJobs(scope())

        jobs.recoverOnStart()
        runCurrent()

        assertEquals(emptySet(), jobs.observeResumed().first(), "a new upload is not picked up where it stopped")
        assertEquals("url-1", st.jobs.get("job-1")?.uploadUrl, "the new address replaces the gone one")
        assertEquals("new-uuid", st.uploader.sent.single().bookUuid)

        st.uploader.gate!!.complete(Unit)
        advanceUntilIdle()

        assertEquals(CopyJobState.Done, st.jobs.get("job-1")?.state)
        assertEquals(1, st.uploader.sent.size, "one upload, so one Storyteller book")
    }

    @Test
    fun aRetryThatStartsANewUploadDropsAnEarlierMark() = runTest {
        leftUploading()
        st.fetcher.files[staged] = 100
        st.uploader.failure = com.retro99.server.api.StorytellerUploadFailure.Offline
        val jobs = st.storytellerJobs(scope())
        jobs.recoverOnStart()
        advanceUntilIdle()
        assertEquals(setOf("job-1"), jobs.observeResumed().first())

        st.uploader.failure = null
        st.uploader.gone += st.jobs.get("job-1")!!.uploadUrl!!
        jobs.retry("job-1")
        advanceUntilIdle()

        assertEquals(emptySet(), jobs.observeResumed().first())
    }
}

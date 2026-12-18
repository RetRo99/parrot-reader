package com.retro99.books.domain.copy

import com.retro99.books.domain.model.links.BookLink
import com.retro99.books.domain.model.links.CopyKey
import com.retro99.books.domain.model.links.CopySource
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
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** R2 step 5: a copy to Storyteller survives an app restart, and sign-out ends it. */
class StorytellerCopyRecoveryTest {
    private val st = StorytellerWorld()
    private val target = CopyKey(CopySource.Storyteller, "new-uuid")
    private val staged = "/staging/copy_job-1.epub"

    private fun TestScope.scope() = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))

    /** What a dead process left: the ABS EPUB staged and half uploaded at url-stored. */
    private suspend fun leftUploading(state: CopyJobState = CopyJobState.Uploading, uploadedFiles: Int = 0) {
        st.jobs.save(
            CopyJob(
                jobId = "job-1",
                request = storytellerRequest(source = ABS_SOURCE),
                state = state,
                stagingPath = staged.takeIf { uploadedFiles == 0 },
                downloadedBytes = 100L.takeIf { uploadedFiles == 0 },
                targetKey = target,
                uploadUrl = "url-stored".takeIf { uploadedFiles == 0 },
                uploadedBytes = 50L.takeIf { uploadedFiles == 0 },
                uploadedFiles = uploadedFiles,
                createdAt = "t",
                updatedAt = "t",
            ),
        )
    }

    @Test
    fun anUnfinishedUploadResumesAtItsStoredUrl() = runTest {
        leftUploading()
        st.fetcher.files[staged] = 100

        st.storytellerJobs(scope()).recoverOnStart()
        advanceUntilIdle()

        val sent = st.uploader.sent.single()
        assertEquals("url-stored", sent.resumeUrl)
        assertEquals("new-uuid", sent.bookUuid)
        assertTrue(st.calls.none { call -> call.startsWith("fetch:") })
        assertEquals(CopyJobState.Done, st.jobs.get("job-1")?.state)
        assertTrue(BookLink("link-1", setOf(ABS_SOURCE, target)) in st.links.links.value)
    }

    @Test
    fun aStagedFileThatIsGoneIsFetchedAgainAndUploadedAfresh() = runTest {
        leftUploading()

        st.storytellerJobs(scope()).recoverOnStart()
        advanceUntilIdle()

        assertTrue("fetch:/api/items/abs-1/file/7->$staged" in st.calls)
        // The old upload held other bytes' offset: it is dropped, not resumed.
        assertEquals(listOf("url-stored"), st.uploader.cancelled)
        assertNull(st.uploader.sent.single().resumeUrl)
        assertEquals(CopyJobState.Done, st.jobs.get("job-1")?.state)
    }

    @Test
    fun anUploadThatFinishedBeforeTheLinkIsOnlyLinked() = runTest {
        leftUploading(state = CopyJobState.Linking, uploadedFiles = 1)

        st.storytellerJobs(scope()).recoverOnStart()
        advanceUntilIdle()

        assertTrue(st.uploader.sent.isEmpty())
        assertTrue(st.calls.none { call -> call.startsWith("fetch:") })
        assertEquals(CopyJobState.Done, st.jobs.get("job-1")?.state)
        assertTrue(BookLink("link-1", setOf(ABS_SOURCE, target)) in st.links.links.value)
    }

    @Test
    fun parrotCloudsRecoveryAndStartLeaveStorytellerCopiesAlone() = runTest {
        leftUploading()
        st.fetcher.files[staged] = 100
        val parrotCloud = st.world.copyJobs(scope())

        parrotCloud.recoverOnStart()
        advanceUntilIdle()
        val start = parrotCloud.start(request(source = ABS_SOURCE))

        assertEquals(CopyJobState.Uploading, st.jobs.get("job-1")?.state)
        assertTrue(st.uploader.sent.isEmpty())
        assertIs<CopyStart.Started>(start)
        assertTrue(start.jobId != "job-1", "a Parrot Cloud copy of the same source is its own job")
    }

    @Test
    fun clearAllStopsTheCopyAndDeletesItsStagedFile() = runTest {
        st.uploader.gate = CompletableDeferred()
        val jobs = st.storytellerJobs(scope())
        val start = jobs.start(storytellerRequest(source = ABS_SOURCE)) as CopyStart.Started
        runCurrent()
        assertTrue(st.fetcher.files.isNotEmpty())

        jobs.clearAll()
        advanceUntilIdle()

        assertTrue(st.fetcher.files.isEmpty())
        assertNull(st.jobs.get(start.jobId))
        assertTrue(st.links.links.value.isEmpty())
    }
}

package com.retro99.books.domain.copy

import com.retro99.books.domain.model.links.BookLink
import com.retro99.books.domain.model.links.CopyKey
import com.retro99.books.domain.model.links.CopySource
import com.retro99.server.api.AudiobookshelfUploadFailure
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

/** R3: a copy to Audiobookshelf, its wait for the new item, restarts (D3) and the D4-D7 stops. */
class AudiobookshelfCopyJobsTest {
    private val abs = AudiobookshelfWorld()
    private val item = CopyKey(CopySource.Audiobookshelf, "item-1")

    private fun TestScope.scope() = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))

    private fun TestScope.jobs(cap: Long? = null) = abs.absJobs(this, scope(), cap)

    private suspend fun TestScope.startLibraryCopy(jobs: AudiobookshelfCopyJobs): String {
        abs.st.libraryFiles.files["lib-1/ebook"] = "/library/lib-1_ebook.epub"
        return (jobs.start(absRequest()) as CopyStart.Started).jobId
    }

    /** A job a killed app left, saved as it was. */
    private suspend fun leftJob(state: CopyJobState, uploadUrl: String?, endedAt: String = CLOCK_START.toString()): String {
        abs.st.libraryFiles.files["lib-1/ebook"] = "/library/lib-1_ebook.epub"
        abs.jobs.save(CopyJob("job-1", absRequest(), state, uploadUrl = uploadUrl, createdAt = endedAt, updatedAt = endedAt))
        return "job-1"
    }

    @Test
    fun theItemFoundOnTheThirdPollIsLinked() = runTest {
        abs.uploader.foundOnFind = 3
        val jobs = jobs()
        val jobId = startLibraryCopy(jobs)
        advanceUntilIdle()

        val job = abs.jobs.get(jobId)
        assertEquals(CopyJobState.Done, job?.state)
        assertEquals(item, job?.targetKey)
        assertEquals(3, abs.uploader.finds)
        assertEquals(8_000, currentTime, "polls at 2, 4 and 8 s")
        assertTrue("link:${LIBRARY_SOURCE.value}+${item.value}" in abs.calls)
        assertTrue("refresh:abs-server" in abs.calls)
        assertEquals(listOf("Ann Lee"), abs.uploader.sent.single().authors)
        assertEquals("/library/lib-1_ebook.epub", abs.uploader.sent.single().file.path)
    }

    @Test
    fun anItemNeverFoundIsCopiedNotLinkedYetAfterTenMinutes() = runTest {
        abs.uploader.foundOnFind = null
        val jobs = jobs()
        val jobId = startLibraryCopy(jobs)
        runCurrent()
        assertEquals(CopyJobState.Linking, abs.jobs.get(jobId)?.state, "waiting for ABS to add it (N54)")
        advanceUntilIdle()

        val job = abs.jobs.get(jobId)
        assertEquals(CopyJobState.Done, job?.state)
        assertNull(job?.targetKey, "not linked yet (N63)")
        assertEquals(10.minutes.inWholeMilliseconds, currentTime)
        assertTrue(abs.links.links.value.isEmpty())
    }

    @Test
    fun aRestartedUploadWhoseItemIsThereIsLinkedWithoutUploading() = runTest {
        val jobId = leftJob(CopyJobState.Uploading, ABS_UPLOAD_URL)
        jobs().recoverOnStart()
        advanceUntilIdle()

        assertEquals(CopyJobState.Done, abs.jobs.get(jobId)?.state)
        assertEquals(item, abs.jobs.get(jobId)?.targetKey)
        assertTrue(abs.uploader.sent.isEmpty(), "uploaded again")
    }

    @Test
    fun aRestartedUploadWhoseFolderIsThereWaitsAsIfItEnded() = runTest {
        abs.uploader.foundOnFind = 3
        abs.uploader.existing += ABS_REL_PATH
        val jobId = leftJob(CopyJobState.Uploading, ABS_UPLOAD_URL)
        jobs().recoverOnStart()
        runCurrent()

        assertEquals(CopyJobState.Linking, abs.jobs.get(jobId)?.state)
        advanceUntilIdle()
        assertEquals(CopyJobState.Done, abs.jobs.get(jobId)?.state)
        assertEquals(item, abs.jobs.get(jobId)?.targetKey)
        assertTrue(abs.uploader.sent.isEmpty(), "uploaded again")
    }

    @Test
    fun aRestartedUploadWithNothingOnAbsStartsAgainFromZero() = runTest {
        abs.uploader.foundOnFind = 2
        abs.uploader.gate = CompletableDeferred()
        val jobId = leftJob(CopyJobState.Uploading, ABS_UPLOAD_URL)
        val jobs = jobs()
        jobs.recoverOnStart()
        runCurrent()

        assertEquals(CopyJobState.Uploading, abs.jobs.get(jobId)?.state)
        assertEquals(1, abs.uploader.sent.size)
        assertEquals(setOf(jobId), jobs.observeRestarted().first(), "started again (N56)")
        abs.uploader.gate!!.complete(Unit)
        advanceUntilIdle()
        assertEquals(item, abs.jobs.get(jobId)?.targetKey)
        assertTrue(jobs.observeRestarted().first().isEmpty())
    }

    @Test
    fun aJobKilledWhileWaitingWaitsOnlyTheTimeLeft() = runTest {
        abs.uploader.foundOnFind = null
        val jobId = leftJob(CopyJobState.Linking, ABS_UPLOAD_URL, endedAt = (CLOCK_START - 4.minutes).toString())
        jobs().recoverOnStart()
        advanceUntilIdle()

        assertEquals(CopyJobState.Done, abs.jobs.get(jobId)?.state)
        assertNull(abs.jobs.get(jobId)?.targetKey)
        assertEquals(6.minutes.inWholeMilliseconds, currentTime)
        assertTrue(abs.uploader.sent.isEmpty())
    }

    @Test
    fun aFolderOnAbsStopsTheCopyBeforeAnyUpload() = runTest {
        abs.uploader.existing += ABS_REL_PATH
        val start = jobs().start(absRequest(ABS_SOURCE.copy(source = CopySource.Storyteller)))
        advanceUntilIdle()

        assertEquals(CopyStart.FolderExists, start)
        assertTrue(abs.jobs.observe().first().isEmpty(), "a job was written")
        assertTrue(abs.calls.none { call -> call.startsWith("fetch:") || call.startsWith("abs-upload:") })
    }

    @Test
    fun aFolderThatAppearedBeforeTheUploadFailsTheCopy() = runTest {
        abs.st.world.queue.setInFront(false)
        val jobs = jobs()
        val jobId = startLibraryCopy(jobs)
        abs.uploader.existing += ABS_REL_PATH
        abs.st.world.queue.setInFront(true)
        advanceUntilIdle()

        assertEquals(CopyJobState.Failed, abs.jobs.get(jobId)?.state)
        assertEquals(CopyJobFailure.FolderExists, abs.jobs.get(jobId)?.failure)
        assertTrue(abs.uploader.sent.isEmpty())
    }

    @Test
    fun aBookOverTheWebCapFailsBeforeAnyDownload() = runTest {
        val jobs = jobs(cap = 16L shl 20)
        val source = ABS_SOURCE.copy(source = CopySource.Storyteller)
        val jobId = (jobs.start(absRequest(source, sizeBytes = 20L shl 20)) as CopyStart.Started).jobId
        advanceUntilIdle()

        assertEquals(CopyJobFailure.TooBigForWeb, abs.jobs.get(jobId)?.failure)
        assertTrue(abs.calls.none { call -> call.startsWith("fetch:") || call.startsWith("abs-upload:") })
    }

    @Test
    fun refusalsFailTheCopyAndARetryUploadsFresh() = runTest {
        val causes = mapOf(
            AudiobookshelfUploadFailure.NoPermission to CopyJobFailure.NoPermission,
            AudiobookshelfUploadFailure.TooBig to CopyJobFailure.TooBigForWeb,
        )
        val jobs = jobs()
        causes.forEach { (failure, cause) ->
            abs.jobs.deleteAll()
            abs.uploader.failure = failure
            val jobId = startLibraryCopy(jobs)
            advanceUntilIdle()
            assertEquals(cause, abs.jobs.get(jobId)?.failure)
            assertNull(abs.jobs.get(jobId)?.uploadUrl, "$failure left an upload to look for")
        }
        abs.uploader.failure = AudiobookshelfUploadFailure.Offline
        val jobId = startLibraryCopy(jobs)
        advanceUntilIdle()
        assertEquals(CopyJobFailure.ServerOffline, abs.jobs.get(jobId)?.failure)
        assertEquals(ABS_UPLOAD_URL, abs.jobs.get(jobId)?.uploadUrl, "offline may have reached ABS")
    }

    @Test
    fun cancellingTheUploadAbortsItAndKeepsTheFolderUntilOk() = runTest {
        abs.uploader.gate = CompletableDeferred()
        val jobs = jobs()
        val jobId = startLibraryCopy(jobs)
        runCurrent()
        assertEquals(CopyJobState.Uploading, abs.jobs.get(jobId)?.state)

        jobs.cancel(jobId)
        assertTrue(abs.uploader.aborted, "the request was not aborted")
        assertEquals(CopyJobState.Cancelled, abs.jobs.get(jobId)?.state)
        assertEquals(ABS_UPLOAD_URL, abs.jobs.get(jobId)?.uploadUrl, "the notice needs the folder (N60/N61)")
        jobs.dismiss(jobId)
        assertNull(abs.jobs.get(jobId)?.uploadUrl)
    }

    @Test
    fun cancellingBeforeTheUploadLeavesNoNotice() = runTest {
        abs.st.fetcher.gate = CompletableDeferred()
        val jobs = jobs()
        val source = ABS_SOURCE.copy(source = CopySource.Storyteller)
        val jobId = (jobs.start(absRequest(source)) as CopyStart.Started).jobId
        runCurrent()
        assertEquals(CopyJobState.Downloading, abs.jobs.get(jobId)?.state)

        jobs.cancel(jobId)
        assertEquals(CopyJobState.Cancelled, abs.jobs.get(jobId)?.state)
        assertNull(abs.jobs.get(jobId)?.uploadUrl)
    }

    @Test
    fun duplicateRulesAreStorytellersWithAudiobookshelfKeys() = runTest {
        val jobs = jobs()
        assertEquals(CopyStart.Refused(CopyRefusal.SameSource), jobs.start(absRequest(ABS_SOURCE)))
        abs.links.links.value = listOf(BookLink("link-1", setOf(LIBRARY_SOURCE, item)))
        assertEquals(CopyStart.AlreadyLinked(item), jobs.start(absRequest()))
        assertTrue(abs.uploader.sent.isEmpty())
    }
}

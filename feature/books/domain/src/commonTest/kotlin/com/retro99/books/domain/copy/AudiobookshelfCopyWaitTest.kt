package com.retro99.books.domain.copy

import com.retro99.server.api.AudiobookshelfUploadFolder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** R3 fix round 1: the wait outside the queue (F1), D4 on a restart (F2), progress saves (F3), cancel while waiting (F4). */
class AudiobookshelfCopyWaitTest {
    private val abs = AudiobookshelfWorld()
    private val queue get() = abs.st.world.queue

    private fun TestScope.scope() = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))

    private suspend fun startLibraryCopy(jobs: AudiobookshelfCopyJobs, sizeBytes: Long? = null): String {
        abs.st.libraryFiles.files["lib-1/ebook"] = "/library/lib-1_ebook.epub"
        return (jobs.start(absRequest(sizeBytes = sizeBytes)) as CopyStart.Started).jobId
    }

    @Test
    fun aStorytellerCopyQueuedDuringTheWaitRunsBeforeTheWaitEnds() = runTest {
        abs.uploader.foundOnFind = null
        val jobs = abs.absJobs(this, scope())
        val absId = startLibraryCopy(jobs)
        runCurrent()
        assertEquals(CopyJobState.Linking, abs.jobs.get(absId)?.state)
        assertTrue(queue.pending.value.isEmpty(), "the wait keeps the copy in the queue and the keep-alive on")

        val storyteller = abs.st.storytellerJobs(scope())
        val stId = (storyteller.start(storytellerRequest()) as CopyStart.Started).jobId
        advanceTimeBy(1.minutes)
        runCurrent()
        assertEquals(CopyJobState.Done, abs.jobs.get(stId)?.state, "the Storyteller copy waited for the ABS wait")
        assertEquals(CopyJobState.Linking, abs.jobs.get(absId)?.state)
        assertTrue(queue.pending.value.isEmpty(), "no copy runs, the keep-alive should let go")

        val finds = abs.uploader.finds
        jobs.clearAll()
        advanceUntilIdle()
        assertEquals(finds, abs.uploader.finds, "sign-out did not stop the poll")
    }

    @Test
    fun aRestartedWaitPollsWithoutTheQueue() = runTest {
        queue.setInFront(false)
        abs.st.libraryFiles.files["lib-1/ebook"] = "/library/lib-1_ebook.epub"
        val endedAt = (CLOCK_START - 4.minutes).toString()
        abs.jobs.save(CopyJob("job-1", absRequest(), CopyJobState.Linking, uploadUrl = ABS_UPLOAD_URL, createdAt = endedAt, updatedAt = endedAt))
        abs.absJobs(this, scope()).recoverOnStart()
        advanceUntilIdle()

        assertEquals(CopyJobState.Done, abs.jobs.get("job-1")?.state, "the wait was held by the queue")
        assertEquals("item-1", abs.jobs.get("job-1")?.targetKey?.id)
        assertTrue(queue.pending.value.isEmpty())
    }

    @Test
    fun aRestartIntoAChangedFolderThatIsThereDoesNotUpload() = runTest {
        abs.uploader.foundOnFind = null
        abs.uploader.folder = AudiobookshelfUploadFolder("lib-b", "fol-2", "/more-audiobooks")
        abs.uploader.existing += ABS_REL_PATH
        abs.st.libraryFiles.files["lib-1/ebook"] = "/library/lib-1_ebook.epub"
        val at = CLOCK_START.toString()
        abs.jobs.save(CopyJob("job-1", absRequest(), CopyJobState.Uploading, uploadUrl = ABS_UPLOAD_URL, createdAt = at, updatedAt = at))
        abs.absJobs(this, scope()).recoverOnStart()
        advanceUntilIdle()

        assertTrue(abs.uploader.sent.isEmpty(), "uploaded into a folder that is there")
        assertEquals(CopyJobState.Failed, abs.jobs.get("job-1")?.state)
        assertEquals(CopyJobFailure.FolderExists, abs.jobs.get("job-1")?.failure, "N47/N48")
    }

    @Test
    fun aSixteenMibUploadSavesTheRowAtMostSeventeenTimes() = runTest {
        val size = 16L shl 20
        abs.uploader.progress = (1..256).map { read -> read * 65_536L }
        val jobId = startLibraryCopy(abs.absJobs(this, scope()), sizeBytes = size)
        advanceUntilIdle()

        val saves = abs.jobs.saved.count { job -> job.jobId == jobId && job.state == CopyJobState.Uploading }
        assertTrue(saves <= 17, "saved $saves times while uploading")
        assertEquals(size, abs.jobs.saved.first { job -> job.state == CopyJobState.Linking }.uploadedBytes, "the end")
    }

    @Test
    fun aSmallBookStillMoves() = runTest {
        val size = 512L shl 10
        abs.uploader.progress = (1..8).map { read -> read * 65_536L }
        val jobId = startLibraryCopy(abs.absJobs(this, scope()), sizeBytes = size)
        advanceUntilIdle()

        val moving = abs.jobs.saved.count { job -> job.jobId == jobId && job.state == CopyJobState.Uploading && (job.uploadedBytes ?: 0) in 1 until size }
        assertTrue(moving >= 4, "the bar moved $moving times")
    }

    @Test
    fun cancellingAfterTheUploadEndedIsCopiedNotLinkedYet() = runTest {
        abs.uploader.foundOnFind = null
        val jobs = abs.absJobs(this, scope())
        val jobId = startLibraryCopy(jobs)
        runCurrent()
        advanceTimeBy(5.seconds)
        assertEquals(CopyJobState.Linking, abs.jobs.get(jobId)?.state)
        val finds = abs.uploader.finds

        jobs.cancel(jobId)
        advanceUntilIdle()
        val job = abs.jobs.get(jobId)
        assertEquals(CopyJobState.Done, job?.state, "N63/N64, not cancelled (N60/N61)")
        assertNull(job?.targetKey)
        assertNull(job?.uploadUrl)
        assertEquals(finds, abs.uploader.finds, "the poll went on after cancel")
        assertTrue(currentTime < 1.minutes.inWholeMilliseconds)
    }
}

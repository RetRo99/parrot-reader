package com.retro99.books.domain.copy

import com.retro99.books.domain.BookFileTransferRejectedException
import com.retro99.books.domain.copy.CopyJobState.Cancelled
import com.retro99.books.domain.copy.CopyJobState.Done
import com.retro99.books.domain.copy.CopyJobState.Downloading
import com.retro99.books.domain.copy.CopyJobState.Failed
import com.retro99.books.domain.copy.CopyJobState.Importing
import com.retro99.books.domain.copy.CopyJobState.Linking
import com.retro99.books.domain.copy.CopyJobState.Queued
import com.retro99.books.domain.copy.CopyJobState.Uploading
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
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail

/** R1 step 1: the copy job's states, refusals and the attestation gate. */
class ParrotCloudCopyJobsTest {
    private val world = CopyJobWorld()

    // Not backgroundScope: advanceUntilIdle does not run background work.
    private fun TestScope.copyJobs() =
        world.copyJobs(CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler)))

    private suspend fun TestScope.started(copyJobs: ParrotCloudCopyJobs, request: CopyRequest = request()): String {
        val start = copyJobs.start(request)
        return (start as? CopyStart.Started)?.jobId ?: fail("Expected a started copy, got $start")
    }

    private suspend fun job(jobId: String) = world.jobs.get(jobId) ?: fail("No job $jobId")

    @Test
    fun anEbookGoesThroughEveryStateIntoTheBackup() = runTest {
        val copyJobs = copyJobs()

        val jobId = started(copyJobs)
        advanceUntilIdle()

        assertEquals(listOf(Queued, Downloading, Importing, Linking, Uploading, Done), world.jobs.history[jobId].orEmpty().toList())
        val job = job(jobId)
        val target = CopyKey(CopySource.Library, "library-book-1")
        assertEquals(target, job.targetKey)
        assertEquals("transfer-library-book-1", job.transferId)
        assertNull(job.failure)
        assertEquals(
            listOf(
                "fetch:storyteller:st-uuid-1",
                "import:/staging/$jobId.epub",
                "link:storyteller:st-uuid-1+library:library-book-1",
                "upload:parrot-cloud:library-book-1:ebook",
            ),
            world.calls,
        )
        assertTrue(world.fetcher.files.isEmpty(), "the staged file moved into the library")
    }

    @Test
    fun theBackupGetsTheFormatTheImportFound() = runTest {
        world.importer.mediaType = "readaloud"
        val copyJobs = copyJobs()

        val jobId = started(copyJobs, request(mediaType = "readaloud"))
        advanceUntilIdle()

        assertEquals("readaloud", job(jobId).targetMediaType)
        assertTrue("upload:parrot-cloud:library-book-1:readaloud" in world.calls)
    }

    @Test
    fun anAudiobookIsRefusedAndNothingIsWritten() = runTest {
        val copyJobs = copyJobs()

        val start = copyJobs.start(request(mediaType = "audiobook"))
        advanceUntilIdle()

        assertEquals(CopyStart.Refused(CopyRefusal.AudiobookNotSupported), start)
        assertTrue(world.jobs.all().isEmpty())
        assertTrue(world.calls.isEmpty())
    }

    @Test
    fun withoutTheRightsAttestationNothingStarts() = runTest {
        world.attestations.required = true
        val copyJobs = copyJobs()

        val start = copyJobs.start(request())
        advanceUntilIdle()

        assertEquals(CopyStart.Refused(CopyRefusal.RightsAttestationRequired), start)
        assertTrue(world.jobs.all().isEmpty())
        assertTrue(world.calls.isEmpty())
    }

    @Test
    fun anAttestationThatLapsesBeforeTheUploadStopsTheJobWithoutUploading() = runTest {
        world.fetcher.gate = CompletableDeferred()
        val copyJobs = copyJobs()
        val jobId = started(copyJobs)
        runCurrent()

        world.attestations.required = true
        world.fetcher.gate!!.complete(Unit)
        advanceUntilIdle()

        val job = job(jobId)
        assertEquals(Failed, job.state)
        assertEquals(CopyJobFailure.RightsAttestationRequired, job.failure)
        assertTrue(world.calls.none { call -> call.startsWith("upload:") })
    }

    @Test
    fun aLibraryBookIsNotCopiedIntoItsOwnLibrary() = runTest {
        val start = copyJobs().start(request(source = CopyKey(CopySource.Library, "lib-1")))

        assertEquals(CopyStart.Refused(CopyRefusal.SameSource), start)
    }

    @Test
    fun noCopyWhenParrotCloudTakesNoUploads() = runTest {
        world.transfers.uploads = false

        val start = copyJobs().start(request())

        assertEquals(CopyStart.Refused(CopyRefusal.ParrotCloudUnavailable), start)
    }

    @Test
    fun aFailedDownloadEndsFailed() = runTest {
        world.fetcher.fails = true
        val copyJobs = copyJobs()

        val jobId = started(copyJobs)
        advanceUntilIdle()

        assertEquals(listOf(Queued, Downloading, Failed), world.jobs.history[jobId].orEmpty().toList())
        assertEquals(CopyJobFailure.DownloadFailed, job(jobId).failure)
    }

    @Test
    fun aFailedImportKeepsTheStagedFileAndRetryImportsItWithoutDownloadingAgain() = runTest {
        world.importer.fails = true
        val copyJobs = copyJobs()
        val jobId = started(copyJobs)
        advanceUntilIdle()
        assertEquals(CopyJobFailure.ImportFailed, job(jobId).failure)
        assertTrue("/staging/$jobId.epub" in world.fetcher.files)

        world.importer.fails = false
        copyJobs.retry(jobId)
        advanceUntilIdle()

        assertEquals(Done, job(jobId).state)
        assertNull(job(jobId).failure)
        assertEquals(1, world.calls.count { call -> call.startsWith("fetch:") })
    }

    @Test
    fun aRejectedUploadEndsFailed() = runTest {
        world.transfers.failures += BookFileTransferRejectedException("protected_file")
        val copyJobs = copyJobs()

        val jobId = started(copyJobs)
        advanceUntilIdle()

        assertEquals(Failed, job(jobId).state)
        assertEquals(CopyJobFailure.UploadRejected, job(jobId).failure)
    }

    @Test
    fun theUploadWaitsUntilTheBooksMetadataHasSynced() = runTest {
        repeat(2) { world.transfers.failures += IllegalStateException("Book metadata must sync before its file can be backed up") }
        val copyJobs = copyJobs()

        val jobId = started(copyJobs)
        advanceUntilIdle()

        assertEquals(Done, job(jobId).state)
        assertEquals(3, world.calls.count { call -> call.startsWith("upload:") })
    }

    @Test
    fun anUploadThatNeverGetsInStaysWaitingAndTheNextStartQueuesIt() = runTest {
        repeat(12) { world.transfers.failures += IllegalStateException("not synced") }
        val copyJobs = copyJobs()
        val jobId = started(copyJobs)
        advanceUntilIdle()
        assertEquals(Uploading, job(jobId).state)
        assertNull(job(jobId).transferId)

        world.calls.clear()
        copyJobs.recoverOnStart()
        advanceUntilIdle()

        assertEquals(Done, job(jobId).state)
        assertEquals(listOf("settle", "link:storyteller:st-uuid-1+library:library-book-1", "upload:parrot-cloud:library-book-1:ebook"), world.calls)
    }

    @Test
    fun cancelStopsTheDownloadAndDeletesTheStagedFile() = runTest {
        world.fetcher.gate = CompletableDeferred()
        val copyJobs = copyJobs()
        val jobId = started(copyJobs)
        runCurrent()
        assertEquals(Downloading, job(jobId).state)
        world.fetcher.files["/staging/$jobId.epub"] = 10 // a partial file

        copyJobs.cancel(jobId)
        advanceUntilIdle()

        assertEquals(Cancelled, job(jobId).state)
        assertTrue(world.fetcher.files.isEmpty())
        assertTrue(world.calls.none { call -> call.startsWith("import:") })
    }

    @Test
    fun cancelDropsAFailedCopyAndItsStagedFile() = runTest {
        world.importer.fails = true
        val copyJobs = copyJobs()
        val jobId = started(copyJobs)
        advanceUntilIdle()
        assertEquals(Failed, job(jobId).state)
        assertTrue(world.fetcher.files.isNotEmpty(), "a failed copy keeps its file for Try again")

        copyJobs.cancel(jobId)
        advanceUntilIdle()

        assertEquals(Cancelled, job(jobId).state)
        assertTrue(world.fetcher.files.isEmpty())
    }

    @Test
    fun aCancelledCopyCanBeRetried() = runTest {
        world.fetcher.gate = CompletableDeferred()
        val copyJobs = copyJobs()
        val jobId = started(copyJobs)
        runCurrent()
        copyJobs.cancel(jobId)
        advanceUntilIdle()

        world.fetcher.gate = null
        copyJobs.retry(jobId)
        advanceUntilIdle()

        assertEquals(Done, job(jobId).state)
    }

    @Test
    fun retryLeavesAFinishedCopyAlone() = runTest {
        val copyJobs = copyJobs()
        val jobId = started(copyJobs)
        advanceUntilIdle()
        world.calls.clear()

        copyJobs.retry(jobId)
        advanceUntilIdle()

        assertEquals(Done, job(jobId).state)
        assertTrue(world.calls.isEmpty())
    }

    @Test
    fun copiesRunOneAtATime() = runTest {
        world.fetcher.gate = CompletableDeferred()
        val copyJobs = copyJobs()
        val first = started(copyJobs)
        val second = started(copyJobs, request(source = CopyKey(CopySource.Audiobookshelf, "abs-1")))
        runCurrent()

        assertEquals(Downloading, job(first).state)
        assertEquals(Queued, job(second).state)

        world.fetcher.gate!!.complete(Unit)
        advanceUntilIdle()
        assertEquals(Done, job(first).state)
        assertEquals(Done, job(second).state)
    }
}

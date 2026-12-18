package com.retro99.books.domain.copy

import com.retro99.books.domain.model.links.BookLink
import com.retro99.books.domain.model.links.CopyKey
import com.retro99.books.domain.model.links.CopySource
import com.retro99.server.api.StorytellerUploadFailure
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
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/** R2 step 3: a copy to Storyteller fetches, uploads with tus under a fresh uuid, then links. */
@OptIn(ExperimentalUuidApi::class)
class StorytellerCopyJobsTest {
    private val st = StorytellerWorld()

    private fun TestScope.storytellerJobs() =
        st.storytellerJobs(CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler)))

    private suspend fun TestScope.copy(request: CopyRequest): CopyJob {
        val start = storytellerJobs().start(request) as CopyStart.Started
        advanceUntilIdle()
        return st.jobs.get(start.jobId)!!
    }

    @Test
    fun theNewBookGetsAFreshRandomUuidNeverTheSources() = runTest {
        st.libraryFiles.files["lib-1/ebook"] = "/library/lib-1_ebook.epub"
        st.libraryFiles.files["lib-2/ebook"] = "/library/lib-2_ebook.epub"

        val first = copy(storytellerRequest())
        val second = copy(storytellerRequest(source = CopyKey(CopySource.Library, "lib-2")))

        val firstUuid = first.targetKey!!.id
        assertEquals(CopySource.Storyteller, first.targetKey?.source)
        assertEquals(firstUuid, Uuid.parse(firstUuid).toString(), "a uuid")
        assertNotEquals(LIBRARY_SOURCE.id, firstUuid)
        assertNotEquals(firstUuid, second.targetKey!!.id)
        // The uuid sent to Storyteller is the one linked.
        assertEquals(listOf(firstUuid, second.targetKey!!.id), st.uploader.sent.map { sent -> sent.bookUuid })
        assertTrue(BookLink("link-1", setOf(LIBRARY_SOURCE, first.targetKey!!)) in st.links.links.value)
    }

    @Test
    fun aLibraryEpubOnTheDeviceIsUploadedInPlaceAndKept() = runTest {
        st.libraryFiles.files["lib-1/ebook"] = "/library/lib-1_ebook.epub"

        val job = copy(storytellerRequest())

        assertEquals(CopyJobState.Done, job.state)
        val sent = st.uploader.sent.single()
        assertEquals("st-server", sent.serverId)
        assertEquals("/library/lib-1_ebook.epub", sent.file.path)
        assertEquals("A Book.epub", sent.file.name)
        assertEquals("ebook", sent.file.mediaType)
        assertTrue(st.calls.none { call -> call.startsWith("fetch:") || call.startsWith("delete:") || call.startsWith("download:") })
        assertTrue(st.uploader.details.isEmpty(), "an EPUB brings its own details")
        assertEquals<List<CopyJobState>?>(listOf(CopyJobState.Queued, CopyJobState.Uploading, CopyJobState.Linking, CopyJobState.Done), st.jobs.history[job.jobId])
        assertTrue("refresh:st-server" in st.calls)
    }

    @Test
    fun aLibraryBookOnlyInParrotCloudIsDownloadedFirst() = runTest {
        val job = copy(storytellerRequest(mediaType = "readaloud"))

        assertEquals(CopyJobState.Done, job.state)
        val downloadAt = st.calls.indexOf("download:parrot-cloud:lib-1:readaloud")
        val uploadAt = st.calls.indexOf("upload:/library/lib-1_readaloud.epub")
        assertTrue(downloadAt in 0 until uploadAt, st.calls.toString())
    }

    @Test
    fun aLibraryBookThatCannotBeDownloadedFails() = runTest {
        st.cloud.fails = true

        val job = copy(storytellerRequest())

        assertEquals(CopyJobState.Failed, job.state)
        assertEquals(CopyJobFailure.DownloadFailed, job.failure)
        assertTrue(st.uploader.sent.isEmpty())
    }

    @Test
    fun anAudiobookshelfEpubIsStagedUploadedAndTheStagedFileDeleted() = runTest {
        val job = copy(storytellerRequest(source = ABS_SOURCE))

        assertEquals(CopyJobState.Done, job.state)
        val staged = "/staging/copy_${job.jobId}.epub"
        assertTrue("fetch:/api/items/abs-1/file/7->$staged" in st.calls, st.calls.toString())
        assertEquals(staged, st.uploader.sent.single().file.path)
        assertTrue("delete:$staged" in st.calls)
        assertTrue(st.fetcher.files.isEmpty())
        assertTrue(BookLink("link-1", setOf(ABS_SOURCE, job.targetKey!!)) in st.links.links.value)
    }

    @Test
    fun anAudiobookshelfAudiobookGoesFileByFileThenGetsItsTitleAndAuthors() = runTest {
        val job = copy(
            storytellerRequest(
                source = ABS_SOURCE,
                mediaType = "audiobook",
                sourceFilePath = "/api/items/abs-1/file/1|/api/items/abs-1/file/2|/x/part3.m4b",
            ),
        )

        assertEquals(CopyJobState.Done, job.state)
        val id = job.jobId
        assertEquals(
            listOf("/staging/copy_${id}_0.audio", "/staging/copy_${id}_1.audio", "/staging/copy_${id}_2.m4b"),
            st.uploader.sent.map { sent -> sent.file.path },
        )
        assertEquals(listOf("A Book - 01.audio", "A Book - 02.audio", "A Book - 03.m4b"), st.uploader.sent.map { it.file.name })
        assertTrue(st.uploader.sent.all { sent -> sent.file.totalAudioFiles == 3 && sent.file.mediaType == "audiobook" })
        assertTrue(st.uploader.sent.all { sent -> sent.bookUuid == job.targetKey!!.id })
        // One track on disk at a time: each is deleted before the next is fetched.
        val order = st.calls.filter { call -> call.startsWith("fetch:") || call.startsWith("delete:") }
        assertEquals(listOf("fetch", "delete", "fetch", "delete", "fetch", "delete"), order.map { it.substringBefore(':') })
        assertEquals(listOf(Triple(job.targetKey!!.id, "A Book", listOf("Ann Lee"))), st.uploader.details)
        val linkAt = st.calls.indexOfFirst { call -> call.startsWith("link:") }
        assertTrue(linkAt < st.calls.indexOf("details:${job.targetKey!!.id}"), "linked as soon as the upload ends")
    }

    @Test
    fun theLinkIsWrittenOnlyAfterTheLastUploadEnds() = runTest {
        st.uploader.gate = CompletableDeferred()
        val jobs = storytellerJobs()
        val start = jobs.start(
            storytellerRequest(source = ABS_SOURCE, mediaType = "audiobook", sourceFilePath = "/a/1|/a/2"),
        ) as CopyStart.Started
        runCurrent()

        // First file is mid-upload: no link yet.
        assertEquals(CopyJobState.Uploading, st.jobs.get(start.jobId)?.state)
        assertTrue(st.links.links.value.isEmpty())
        st.uploader.gate!!.complete(Unit)
        advanceUntilIdle()

        assertEquals(2, st.uploader.sent.size)
        val lastUploadAt = st.calls.indexOfLast { call -> call.startsWith("upload:") }
        val linkAt = st.calls.indexOfFirst { call -> call.startsWith("link:") }
        assertTrue(lastUploadAt < linkAt, st.calls.toString())
    }

    @Test
    fun aRefusedLinkFailsTheCopy() = runTest {
        st.libraryFiles.files["lib-1/ebook"] = "/library/lib-1_ebook.epub"
        // The library book is already linked to another Storyteller copy, set after the start.
        val jobs = storytellerJobs()
        st.uploader.gate = CompletableDeferred()
        val start = jobs.start(storytellerRequest()) as CopyStart.Started
        runCurrent()
        st.links.links.value = listOf(BookLink("l", setOf(LIBRARY_SOURCE, CopyKey(CopySource.Storyteller, "other"))))
        st.uploader.gate!!.complete(Unit)
        advanceUntilIdle()

        val job = st.jobs.get(start.jobId)!!
        assertEquals(CopyJobState.Failed, job.state)
        assertEquals(CopyJobFailure.LinkRefused, job.failure)
    }

    @Test
    fun failuresNameTheCause() = runTest {
        st.libraryFiles.files["lib-1/ebook"] = "/library/lib-1_ebook.epub"
        val expected = mapOf(
            StorytellerUploadFailure.NoPermission to CopyJobFailure.NoPermission,
            StorytellerUploadFailure.Offline to CopyJobFailure.ServerOffline,
            StorytellerUploadFailure.FileMissing to CopyJobFailure.FileMissing,
            StorytellerUploadFailure.Failed to CopyJobFailure.UploadFailed,
        )
        expected.forEach { (failure, copyFailure) ->
            st.uploader.failure = failure
            val job = copy(storytellerRequest(source = CopyKey(CopySource.Library, "lib-1")).copy(title = failure.name))
            assertEquals(CopyJobState.Failed, job.state)
            assertEquals(copyFailure, job.failure)
            assertEquals("url-${expected.keys.indexOf(failure) + 1}", job.uploadUrl, "kept for Try again")
        }
        assertTrue(st.links.links.value.isEmpty())
    }

    @Test
    fun aMissingStagedFileOrDetailsNotSavedFail() = runTest {
        st.uploader.detailsFailure = StorytellerUploadFailure.NoPermission

        val audio = copy(storytellerRequest(source = ABS_SOURCE, mediaType = "audiobook", sourceFilePath = "/a/1"))

        assertEquals(CopyJobFailure.MetadataNotSaved, audio.failure)
        assertTrue(st.links.links.value.isNotEmpty(), "the book is there and linked")
    }

    @Test
    fun cancelDeletesTheTusUploadAndTheStagedFile() = runTest {
        st.uploader.gate = CompletableDeferred()
        val jobs = storytellerJobs()
        val start = jobs.start(storytellerRequest(source = ABS_SOURCE)) as CopyStart.Started
        runCurrent()
        val staged = "/staging/copy_${start.jobId}.epub"
        assertTrue(staged in st.fetcher.files)

        jobs.cancel(start.jobId)
        advanceUntilIdle()

        val job = st.jobs.get(start.jobId)!!
        assertEquals(CopyJobState.Cancelled, job.state)
        assertEquals(listOf("url-1"), st.uploader.cancelled)
        assertTrue(st.fetcher.files.isEmpty())
        assertNull(job.uploadUrl)
        assertTrue(st.links.links.value.isEmpty())
    }
}

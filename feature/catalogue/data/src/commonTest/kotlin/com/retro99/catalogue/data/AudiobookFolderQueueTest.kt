package com.retro99.catalogue.data

import com.retro99.catalogue.domain.AcquisitionFailureReason
import com.retro99.catalogue.domain.AcquisitionState.Adding
import com.retro99.catalogue.domain.AcquisitionState.Done
import com.retro99.catalogue.domain.AcquisitionState.Downloading
import com.retro99.catalogue.domain.AcquisitionState.Failed
import com.retro99.catalogue.domain.AcquisitionState.Interrupted
import com.retro99.catalogue.domain.CatalogueBookAddResult
import com.retro99.epub.api.FileHead
import com.retro99.server.api.CatalogueAcquisitionLocator
import com.retro99.server.api.CatalogueDownloadFailure
import com.retro99.server.api.CatalogueDownloadOutcome
import com.retro99.server.api.CatalogueTrack
import com.retro99.server.api.CatalogueTracksOutcome
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** QA-BUG-0633: a catalogue request for an audiobook of several files is one book. */
class AudiobookFolderQueueTest {
    private val folder = "https://dav.example/Saga/"
    private val trackKeys = listOf("t-1", "t-2", "t-3")

    private fun track(key: String, size: Long? = 3000) =
        CatalogueTrack(CatalogueAcquisitionLocator(folder, key, "audio/mpeg#1"), size)

    private fun harness(scope: TestScope, sizes: List<Long?> = listOf(3000, 3000, 3000)): QueueHarness {
        val harness = QueueHarness(scope.backgroundScope)
        harness.checker.head = FileHead("ID3\u0004\u0000".encodeToByteArray() + ByteArray(60), null)
        harness.source.trackLists[folder] = CatalogueTracksOutcome.Tracks(trackKeys.mapIndexed { i, key -> track(key, sizes[i]) })
        return harness
    }

    private fun request() = bookRequest(1, representationKey = "audio/mpeg#1").copy(publicationKey = folder, title = "Saga")

    @Test
    fun `the tracks are downloaded in order and added as one book`() = runTest {
        val harness = harness(this)

        harness.queue.request(request())
        runCurrent()

        assertEquals(Done, harness.state(folder))
        assertEquals(trackKeys, harness.source.calls.map { it.locator.publicationKey })
        val book = harness.adder.calls.single().book
        val paths = listOf(book.path) + book.moreTrackPaths
        assertEquals(3, paths.toSet().size, "every track has its own staged file")
        assertTrue(paths.all { it.endsWith(".mp3") }, paths.toString())
        assertEquals(listOf("-t0001", "-t0002", "-t0003"), paths.map { it.substringBeforeLast('.').takeLast(6) })
        assertEquals("Saga", book.title)
        assertTrue(harness.files.files.isEmpty(), "the import consumed every track")
    }

    @Test
    fun `a book whose tracks together pass the per-book cap is refused before any track is fetched`() = runTest {
        val sixGiB = 6L shl 30
        val harness = harness(this, listOf(sixGiB, sixGiB, sixGiB))

        harness.queue.request(request())
        runCurrent()

        assertEquals(Failed(AcquisitionFailureReason.TooLarge), harness.state(folder))
        assertTrue(harness.source.calls.isEmpty())
    }

    @Test
    fun `tracks of unknown size that pass the per-book cap are stopped while streaming (QA-BUG-2117)`() = runTest {
        val harness = QueueHarness(backgroundScope, maxBookBytes = 4000)
        harness.checker.head = FileHead("ID3\u0004\u0000".encodeToByteArray() + ByteArray(60), null)
        harness.source.trackLists[folder] = CatalogueTracksOutcome.Tracks(trackKeys.map { track(it, null) })
        harness.source.chunks["t-2"] = List(10) { 1000 }

        harness.queue.request(request())
        runCurrent()

        assertEquals(Failed(AcquisitionFailureReason.TooLarge), harness.state(folder))
        assertEquals(listOf("t-1", "t-2"), harness.source.calls.map { it.locator.publicationKey })
        assertTrue(harness.files.files.isEmpty())
        assertTrue((harness.source.delivered["t-2"] ?: 0L) < 10_000L, "the stream stops at the cap, not after the whole track")
    }

    @Test
    fun `progress is the sum over the tracks and the total is known when every track has a size`() = runTest {
        val harness = harness(this)
        val seen = mutableListOf<Pair<Long, Long?>>()
        harness.adder.result = null
        harness.source.afterChunk = { _, index ->
            harness.world.time += 1_000
            if (index == 2) seen += harness.queue.observeAcquisitions().first().single().let { it.bytesSoFar to it.expectedSizeBytes }
        }

        harness.queue.request(request())
        runCurrent()

        assertEquals(listOf<Pair<Long, Long?>>(3000L to 9000L, 6000L to 9000L, 9000L to 9000L), seen)
    }

    @Test
    fun `a track that fails fails the whole book and adds nothing and cancel then leaves nothing behind`() = runTest {
        val harness = harness(this)
        harness.source.failNext("t-2", CatalogueDownloadOutcome.Failed(CatalogueDownloadFailure.Connection))
        val queued = harness.queue.requestQueued(request())
        runCurrent()

        assertEquals(Failed(AcquisitionFailureReason.Connection), harness.state(folder))
        assertEquals(listOf("t-1", "t-2"), harness.source.calls.map { it.locator.publicationKey }, "the tracks after the failed one are not fetched")
        assertTrue(harness.adder.calls.isEmpty(), "no half book")
        // The track that arrived stays for the retry (QA-BUG-2115); the one that did not has nothing on disk.
        assertEquals(1, harness.files.files.size, harness.files.files.keys.toString())

        assertTrue(harness.queue.cancel(queued.requestId))
        runCurrent()
        assertTrue(harness.files.files.isEmpty(), "cancel deletes the kept tracks")
    }

    @Test
    fun `a track that fails for another reason than the connection leaves nothing behind`() = runTest {
        val harness = harness(this)
        harness.source.failNext("t-2", CatalogueDownloadOutcome.Failed(CatalogueDownloadFailure.Refused))

        harness.queue.request(request())
        runCurrent()

        assertEquals(Failed(AcquisitionFailureReason.Refused), harness.state(folder))
        assertTrue(harness.files.files.isEmpty())
    }

    @Test
    fun `a track that is not audio fails the whole book as invalid and every file is deleted`() = runTest {
        val harness = harness(this)
        harness.checker.headOf = { path -> if (path.contains("-t0003")) FileHead(ByteArray(64), null) else null }

        harness.queue.request(request())
        runCurrent()

        assertEquals(Failed(AcquisitionFailureReason.Invalid), harness.state(folder))
        assertTrue(harness.adder.calls.isEmpty())
        assertTrue(harness.files.files.isEmpty())
    }

    @Test
    fun `a library that refuses the tracks fails the book and every staged track is deleted`() = runTest {
        val harness = harness(this)
        harness.adder.result = { CatalogueBookAddResult.Failed(AcquisitionFailureReason.Storage) }

        harness.queue.request(request())
        runCurrent()

        assertEquals(Failed(AcquisitionFailureReason.Storage), harness.state(folder))
        assertTrue(harness.files.files.isEmpty())
    }

    @Test
    fun `cancel in the middle of a book removes the request and every track on disk`() = runTest {
        val harness = harness(this)
        harness.source.hold("t-2")
        val queued = harness.queue.requestQueued(request())
        runCurrent()
        assertEquals(Downloading, harness.state(folder))
        assertTrue(harness.files.files.size >= 2, "the first track is staged and the second is being written")

        assertTrue(harness.queue.cancel(queued.requestId))
        runCurrent()

        assertTrue(harness.states().isEmpty())
        assertTrue(harness.files.files.isEmpty())
        assertTrue(harness.adder.calls.isEmpty())
    }

    @Test
    fun `retry after a failed track skips the tracks that arrived and adds one book (QA-BUG-2115)`() = runTest {
        val harness = harness(this)
        harness.source.failNext("t-3", CatalogueDownloadOutcome.Failed(CatalogueDownloadFailure.Connection))
        val queued = harness.queue.requestQueued(request().copy(expectedSizeBytes = 9000))
        runCurrent()
        assertEquals(Failed(AcquisitionFailureReason.Connection), harness.state(folder))
        assertEquals(9000L, harness.row(folder)!!.expectedSizeBytes, "a failed track does not shrink the book's size")

        assertTrue(harness.queue.retry(queued.requestId))
        runCurrent()

        assertEquals(Done, harness.state(folder))
        assertEquals(listOf("t-1", "t-2", "t-3", "t-3"), harness.source.calls.map { it.locator.publicationKey })
        assertEquals(1, harness.adder.calls.size)
        assertEquals(2, assertNotNull(harness.adder.calls.single().book.moreTrackPaths).size)
        assertTrue(harness.files.files.isEmpty())
    }

    @Test
    fun `retry restarts only the track that was cut short (QA-BUG-2115)`() = runTest {
        val harness = harness(this)
        // t-2 stops at 2000 of its 3000 bytes
        harness.source.chunks["t-2"] = listOf(1000, 1000)
        harness.source.failNext("t-2", CatalogueDownloadOutcome.Complete(2000, 3000))
        val queued = harness.queue.requestQueued(request())
        runCurrent()
        assertEquals(Failed(AcquisitionFailureReason.Connection), harness.state(folder))

        assertTrue(harness.queue.retry(queued.requestId))
        runCurrent()

        assertEquals(Done, harness.state(folder))
        assertEquals(listOf("t-1", "t-2", "t-2", "t-3"), harness.source.calls.map { it.locator.publicationKey })
        assertEquals(1, harness.adder.calls.size)
    }

    @Test
    fun `closing the profile deletes the tracks kept for a failed request (QA-BUG-2115)`() = runTest {
        val harness = harness(this)
        harness.source.failNext("t-3", CatalogueDownloadOutcome.Failed(CatalogueDownloadFailure.Connection))
        harness.queue.requestQueued(request())
        runCurrent()
        assertEquals(2, harness.files.files.size, "two tracks are kept for the retry")

        harness.profileWork.cancel("p1")
        runCurrent()

        assertTrue(harness.files.files.isEmpty(), harness.files.files.keys.toString())
    }

    @Test
    fun `two tracks of the same size swapped between attempts are fetched again (QA-BUG-2115)`() = runTest {
        val harness = harness(this)
        harness.source.failNext("t-3", CatalogueDownloadOutcome.Failed(CatalogueDownloadFailure.Connection))
        val queued = harness.queue.requestQueued(request())
        runCurrent()
        assertEquals(listOf("t-1", "t-2", "t-3"), harness.source.calls.map { it.locator.publicationKey })

        // The folder now lists the first two tracks the other way round: same sizes, same total.
        harness.source.trackLists[folder] = CatalogueTracksOutcome.Tracks(listOf("t-2", "t-1", "t-3").map { track(it) })
        assertTrue(harness.queue.retry(queued.requestId))
        runCurrent()

        assertEquals(Done, harness.state(folder))
        assertEquals(listOf("t-1", "t-2", "t-3", "t-2", "t-1", "t-3"), harness.source.calls.map { it.locator.publicationKey })
    }

    @Test
    fun `a kept track at an index the next attempt never reached is not relabelled by the new listing (QA-BUG-2115)`() = runTest {
        val harness = harness(this)
        // Attempt 1 keeps t-1 at index 0 and t-2 at index 1.
        harness.source.failNext("t-3", CatalogueDownloadOutcome.Failed(CatalogueDownloadFailure.Connection))
        val queued = harness.queue.requestQueued(request())
        runCurrent()

        // The folder is listed again as [t-2, t-1, t-3] (same sizes). Attempt 2 fails on its first fetch, never reaching index 1.
        harness.source.trackLists[folder] = CatalogueTracksOutcome.Tracks(listOf("t-2", "t-1", "t-3").map { track(it) })
        harness.source.failNext("t-2", CatalogueDownloadOutcome.Failed(CatalogueDownloadFailure.Connection))
        assertTrue(harness.queue.retry(queued.requestId))
        runCurrent()
        assertEquals(Failed(AcquisitionFailureReason.Connection), harness.state(folder))

        // Attempt 3 must not take index 1's bytes (t-2's audio) for t-1.
        assertTrue(harness.queue.retry(queued.requestId))
        runCurrent()

        assertEquals(Done, harness.state(folder))
        assertEquals(
            listOf("t-1", "t-2", "t-3", "t-2", "t-2", "t-1", "t-3"),
            harness.source.calls.map { it.locator.publicationKey },
        )
    }

    @Test
    fun `a retry against a shorter listing deletes the kept tracks past its end (QA-BUG-2227)`() = runTest {
        val harness = harness(this)
        // Attempt 1: four tracks of 3000 bytes; the fourth fails, so tracks 1 to 3 are kept.
        harness.source.trackLists[folder] = CatalogueTracksOutcome.Tracks(listOf("a", "b", "c", "d").map { track(it, 3000) })
        harness.source.failNext("d", CatalogueDownloadOutcome.Failed(CatalogueDownloadFailure.Connection))
        val queued = harness.queue.requestQueued(request().copy(expectedSizeBytes = 12000))
        runCurrent()
        assertEquals(3, harness.files.files.size)

        // The folder is now two tracks with the same total; the second one fails again.
        harness.source.trackLists[folder] = CatalogueTracksOutcome.Tracks(listOf(track("a", 3000), track("e", 9000)))
        harness.source.failNext("e", CatalogueDownloadOutcome.Failed(CatalogueDownloadFailure.Connection))
        assertTrue(harness.queue.retry(queued.requestId))
        runCurrent()

        assertEquals(Failed(AcquisitionFailureReason.Connection), harness.state(folder))
        assertEquals(1, harness.files.files.size, harness.files.files.keys.toString())
    }

    @Test
    fun `a track added after the page was shown stops the download and a retry takes the new listing (QA-BUG-2116)`() = runTest {
        // Given: the page showed 3 tracks (9000 bytes); the folder now holds a 4th
        val harness = harness(this)
        harness.source.trackLists[folder] = CatalogueTracksOutcome.Tracks((trackKeys + "t-4").map { track(it) })
        val queued = harness.queue.requestQueued(request().copy(expectedSizeBytes = 9000))
        runCurrent()

        // Then: nothing was fetched, the request says the folder changed and names the size it is now
        assertEquals(Failed(AcquisitionFailureReason.Refused), harness.state(folder))
        assertTrue(harness.source.calls.isEmpty())
        assertEquals(12_000L, harness.row(folder)!!.expectedSizeBytes)

        // When: the person retries, the new listing is the one they now accept
        assertTrue(harness.queue.retry(queued.requestId))
        runCurrent()

        assertEquals(Done, harness.state(folder))
        assertEquals(listOf("t-1", "t-2", "t-3", "t-4"), harness.source.calls.map { it.locator.publicationKey })
    }

    @Test
    fun `a track removed after the page was shown stops the download (QA-BUG-2116)`() = runTest {
        val harness = harness(this)
        harness.source.trackLists[folder] = CatalogueTracksOutcome.Tracks(trackKeys.take(2).map { track(it) })

        harness.queue.request(request().copy(expectedSizeBytes = 9000))
        runCurrent()

        assertEquals(Failed(AcquisitionFailureReason.Refused), harness.state(folder))
        assertTrue(harness.source.calls.isEmpty())
    }

    @Test
    fun `a folder that cannot be listed fails the request without a download`() = runTest {
        val harness = harness(this)
        harness.source.trackLists[folder] = CatalogueTracksOutcome.Failed(CatalogueDownloadFailure.Refused)

        harness.queue.request(request())
        runCurrent()

        assertEquals(Failed(AcquisitionFailureReason.Refused), harness.state(folder))
        assertTrue(harness.source.calls.isEmpty())
        assertTrue(harness.files.files.isEmpty())
    }

    @Test
    fun `the whole book's declared size is checked before the first track is fetched`() = runTest {
        // Given: room for any one track and the margin, but not for all three
        val harness = harness(this)
        harness.files.freeSpace = AcquisitionWorker.MIN_FREE_BYTES + 8_000

        // When
        harness.queue.request(request())
        runCurrent()

        // Then: the same "needs more space" failure as one file, with the whole book's size
        val row = harness.row(folder)!!
        assertEquals(Failed(AcquisitionFailureReason.Storage), harness.state(folder))
        assertEquals(9_000L + AcquisitionWorker.MIN_FREE_BYTES, row.neededBytes)
        assertTrue(harness.source.calls.isEmpty(), "no track was fetched")
        assertTrue(harness.files.files.isEmpty())
    }

    @Test
    fun `tracks without declared sizes are still checked one by one`() = runTest {
        val harness = harness(this, sizes = listOf(null, null, null))
        harness.source.undeclared += trackKeys
        harness.files.freeSpace = AcquisitionWorker.MIN_FREE_BYTES + 8_000

        harness.queue.request(request())
        runCurrent()

        assertEquals(Done, harness.state(folder))
    }

    private val expectedHash = "tracks:" + List(3) { "mp3/3000/sha-3000-3000" }.joinToString(",")

    @Test
    fun `a single audio file is recorded under the library's track-list hash too (QA-BUG-2120)`() = runTest {
        val harness = QueueHarness(backgroundScope)
        harness.checker.head = FileHead("ID3\u0004\u0000".encodeToByteArray() + ByteArray(60), null)

        harness.queue.request(bookRequest(1, representationKey = "audio/mpeg#1"))
        runCurrent()

        val oneTrack = "tracks:mp3/3000/sha-3000-3000"
        assertEquals(oneTrack, harness.adder.calls.single().book.contentHash)
        assertEquals(oneTrack, harness.sources.peek().single().contentHash)
        assertEquals(oneTrack, harness.row("book-1")!!.localHash)
    }

    @Test
    fun `the hash recorded for the book is the library's hash over its tracks`() = runTest {
        val harness = harness(this)

        harness.queue.request(request())
        runCurrent()

        assertEquals(Done, harness.state(folder))
        assertEquals(expectedHash, harness.adder.calls.single().book.contentHash)
        assertEquals(expectedHash, harness.sources.peek().single().contentHash)
    }

    @Test
    fun `a restart after the book reached the library finds it by that hash`() = runTest {
        val harness = harness(this)
        harness.adder.dieAfterAdding = true
        harness.queue.request(request())
        runCurrent()
        assertEquals(Adding, harness.state(folder))
        assertEquals(expectedHash, harness.row(folder)!!.localHash)

        harness.restart().restoreAfterRestart()
        runCurrent()

        assertEquals(Done, harness.state(folder))
        assertEquals("lib-$folder", harness.row(folder)!!.libraryBookId)
        assertEquals(1, harness.adder.calls.size, "not added a second time")
    }

    @Test
    fun `the next start sweeps the track files of a download that was killed in the middle`() = runTest {
        // Given: the first track is down and the second is being written when the app dies
        val harness = harness(this)
        harness.source.hold("t-2")
        harness.queue.request(request())
        runCurrent()
        assertEquals(Downloading, harness.state(folder))
        assertTrue(harness.files.files.keys.any { it.contains("-t0001") } && harness.files.files.keys.any { it.contains("-t0002") })

        // When
        harness.restart().restoreAfterRestart()
        runCurrent()

        // Then
        assertEquals(Interrupted, harness.state(folder))
        assertTrue(harness.files.files.isEmpty(), harness.files.files.keys.toString())
    }

    @Test
    fun `a restart in the middle of adding a multi-track book settles the library and starts again (QA-BUG-2121)`() = runTest {
        val harness = harness(this)
        harness.adder.dieBeforeAdding = true
        harness.queue.request(request())
        runCurrent()
        assertEquals(Adding, harness.state(folder))
        val settledBefore = harness.adder.settled

        harness.restart().restoreAfterRestart()
        runCurrent()

        assertEquals(Interrupted, harness.state(folder))
        assertEquals(settledBefore + 1, harness.adder.settled, "the library settles its half-moved book first")
        assertTrue(harness.files.files.isEmpty(), harness.files.files.keys.toString())
        assertTrue(harness.sources.peek().isEmpty())
        assertTrue(harness.queue.startAgain(harness.row(folder)!!.requestId))
        runCurrent()
        assertEquals(Done, harness.state(folder))
        assertEquals(2, harness.adder.calls.size, "the killed add and the new one")
    }

    @Test
    fun `a request for one audio file asks once and is added as before`() = runTest {
        val harness = QueueHarness(backgroundScope)
        harness.checker.head = FileHead("ID3\u0004\u0000".encodeToByteArray() + ByteArray(60), null)

        harness.queue.request(bookRequest(1, representationKey = "audio/mpeg#1"))
        runCurrent()

        assertEquals(listOf("book-1"), harness.source.tracksAsked)
        assertTrue(harness.adder.calls.single().book.moreTrackPaths.isEmpty())
        assertEquals(Done, harness.state("book-1"))
    }

    @Test
    fun `an ebook request is not asked about tracks`() = runTest {
        val harness = QueueHarness(backgroundScope)
        harness.adder.result = null

        harness.queue.request(bookRequest(1))
        runCurrent()

        assertEquals(Adding, harness.state("book-1"))
        assertTrue(harness.source.tracksAsked.isEmpty())
    }
}

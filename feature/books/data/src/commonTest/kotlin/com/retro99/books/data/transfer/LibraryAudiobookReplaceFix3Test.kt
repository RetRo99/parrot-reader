package com.retro99.books.data.transfer

import com.retro99.books.data.CONTENT_HASH_ALGORITHM
import com.retro99.books.data.sha256
import com.retro99.books.data.toHexString
import com.retro99.books.domain.LibraryAudiobookCloudState
import com.retro99.database.api.cloudfiles.CloudFileTransferEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.time.Duration.Companion.minutes

/**
 * LA3c (docs/library-audiobooks-replace-plan.md, N1 and N3): a stop ends a running replacement,
 * and a track over a slot the server still has as 'deleting' waits for the storage cleanup.
 */
class LibraryAudiobookReplaceFix3Test {

    private fun twelveOldRows() = (0 until 12).map { cloudTrack(it, of = 12) }

    private fun allRows(fixture: AudiobookCloudFixture) = fixture.audiobookRows()
        .sortedBy { it.relativePath }
        .map { Triple(it.relativePath, it.fileName, it.contentHash) }

    private fun tenNewTracks() =
        (0 until 10).map { Triple(trackPath(it), cloudTrackName(it, of = 10), sha256(trackBytes(it)).toHexString()) }

    // -----------------------------------------------------------------------
    // N1: a stop ends a running replacement
    // -----------------------------------------------------------------------

    @Test
    fun aCancelWhileTheReplacementsFirstDeleteHangsQueuesNoTrack() = runTest {
        val fixture = AudiobookCloudFixture(this, trackCount = 10, cloudFiles = twelveOldRows())
        fixture.deletions.holdAt += "file-${trackPath(0)}"
        val transport = AudiobookTransport(fixture.store)
        val engine = fixture.engine(transport)
        launch { runCatching { engine.enqueueUpload(AB_SERVER, AB_BOOK, "audiobook", AB_ATTESTATION) } }
        advanceUntilIdle()

        // The user stops track 3 of the book while the first delete hangs.
        fixture.files.insertTransfer(upload(2, "pending"))
        engine.cancelTransfer("pending-2")
        advanceUntilIdle()
        fixture.deletions.release.complete(Unit)
        advanceUntilIdle()

        assertEquals(emptyList(), transport.reserved, "reserved")
        assertEquals(emptyList(), transport.uploaded, "uploaded")
        assertEquals(listOf("cancelled"), fixture.transfers().filter { it.relativePath == trackPath(2) }.map { it.state })
    }

    @Test
    fun aRemoveWhileTheReplacementsFirstDeleteHangsQueuesNoTrack() = runTest {
        val fixture = AudiobookCloudFixture(this, trackCount = 10, cloudFiles = twelveOldRows())
        fixture.deletions.holdAt += "file-${trackPath(0)}"
        val transport = AudiobookTransport(fixture.store)
        val engine = fixture.engine(transport)
        launch { runCatching { engine.enqueueUpload(AB_SERVER, AB_BOOK, "audiobook", AB_ATTESTATION) } }
        advanceUntilIdle()

        launch { runCatching { engine.deleteRemoteBackup(AB_SERVER, AB_BOOK, "audiobook") } }
        advanceUntilIdle()
        fixture.deletions.release.complete(Unit)
        advanceUntilIdle()

        assertEquals(emptyList(), transport.reserved, "reserved")
        assertEquals(emptyList(), transport.uploaded, "uploaded")
    }

    // -----------------------------------------------------------------------
    // N3: a slot still 'deleting' is waited for
    // -----------------------------------------------------------------------

    @Test
    fun aTrackOverASlotStillDeletingIsRetriedAndGoesUpOnceTheSlotIsFree() = runTest {
        val fixture = AudiobookCloudFixture(this, trackCount = 10, cloudFiles = twelveOldRows())
        val transport = AudiobookTransport(fixture.store, deletingSlots = { fixture.deletions.deleting })
        val engine = fixture.engine(transport)

        engine.enqueueUpload(AB_SERVER, AB_BOOK, "audiobook", AB_ATTESTATION)
        runCurrent()

        assertEquals(listOf(trackPath(0)), transport.reserved, "reserved at once")
        val waiting = fixture.transfers().single { it.relativePath == trackPath(0) }
        assertEquals("pending", waiting.state, "the first new track waits")
        assertNotNull(waiting.nextAttemptAt, "a retry is scheduled")
        assertIs<LibraryAudiobookCloudState.Uploading>(engine.observeLibraryAudiobook(AB_SERVER, AB_BOOK).first())

        advanceTimeBy(5.minutes)
        runCurrent()
        assertEquals(listOf(trackPath(0), trackPath(0)), transport.reserved, "reserved after 5 minutes")

        // The storage cleanup frees the old slots.
        fixture.deletions.deleting.clear()
        advanceTimeBy(5.minutes)
        advanceUntilIdle()

        assertEquals(tenNewTracks(), allRows(fixture))
        assertEquals(
            LibraryAudiobookCloudState.InCloud(trackCount = 10, totalBytes = fixture.trackSizes.sum()),
            engine.observeLibraryAudiobook(AB_SERVER, AB_BOOK).first(),
        )
    }

    @Test
    fun aSlotNeverFreedFailsTheTrackAfter60Minutes() = runTest {
        val fixture = AudiobookCloudFixture(this, trackCount = 10, cloudFiles = twelveOldRows())
        val transport = AudiobookTransport(fixture.store, deletingSlots = { fixture.deletions.deleting })
        val engine = fixture.engine(transport)
        fun track1() = fixture.transfers().single { it.relativePath == trackPath(0) }

        engine.enqueueUpload(AB_SERVER, AB_BOOK, "audiobook", AB_ATTESTATION)
        runCurrent()
        advanceTimeBy(55.minutes)
        runCurrent()

        assertEquals(12, transport.reserved.size, "refusals in the first 55 minutes")
        assertEquals("pending", track1().state, "waiting at 55 minutes")

        advanceTimeBy(5.minutes)
        runCurrent()

        assertEquals(13, transport.reserved.size, "refusals in 60 minutes")
        assertEquals("failed", track1().state, "failed at 60 minutes")
        assertEquals("file_exists", track1().lastError)
        assertEquals(listOf(trackPath(0)), transport.reserved.distinct(), "no other track tried")
    }

    @Test
    fun anEpubOverASlotStillDeletingFailsAtOnce() = runTest {
        val fixture = AudiobookCloudFixture(this, trackCount = 2, withEpub = true)
        // The EPUB's slot is the empty path: file id "file-" in the fixture.
        fixture.deletions.deleting += "file-"
        val transport = AudiobookTransport(fixture.store, deletingSlots = { fixture.deletions.deleting })

        fixture.engine(transport).enqueueUpload(AB_SERVER, AB_BOOK, "ebook", AB_ATTESTATION)
        runCurrent()

        val epub = fixture.transfers().single { it.mediaType == "ebook" }
        assertEquals(listOf(""), transport.reserved)
        assertEquals("failed", epub.state)
        assertEquals("file_exists", epub.lastError)
    }

    private fun upload(index: Int, state: String) = CloudFileTransferEntity(
        transferId = "$state-$index",
        serverId = AB_SERVER,
        direction = "upload",
        libraryBookId = AB_BOOK,
        cloudBookFileId = "file-${trackPath(index)}",
        mediaType = "audiobook",
        stagingPath = null,
        sizeBytes = trackBytes(index).size.toLong(),
        bytesTransferred = 0,
        contentHash = sha256(trackBytes(index)).toHexString(),
        contentHashAlgorithm = CONTENT_HASH_ALGORITHM,
        uploadId = "upload-${trackPath(index)}",
        storagePath = null,
        tusUploadUrl = null,
        tusExpiresAt = null,
        rightsAttestation = Json.encodeToString(AB_ATTESTATION),
        relativePath = trackPath(index),
        sourcePath = "$AB_FOLDER/${trackName(index)}",
        state = state,
        attemptCount = 0,
        nextAttemptAt = null,
        lastError = null,
        createdAt = "2026-10-18T00:00:00Z",
        updatedAt = "2026-10-18T00:00:00Z",
    )
}

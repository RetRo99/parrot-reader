package com.retro99.books.data.transfer

import com.retro99.books.data.CONTENT_HASH_ALGORITHM
import com.retro99.books.data.InMemoryCloudFilesDatabase
import com.retro99.books.data.sha256
import com.retro99.books.data.toHexString
import com.retro99.database.api.cloudfiles.CloudFileTransferEntity
import com.retro99.database.api.cloudfiles.CloudFilesDatabase
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * LA3d (docs/library-audiobooks-replace-plan.md, P1 and P2): one backUp per book at a time, and
 * a cancel made while a backUp runs stops it.
 */
class LibraryAudiobookReplaceFix4Test {

    private fun twelveOldRows() = (0 until 12).map { cloudTrack(it, of = 12) }

    private fun allRows(fixture: AudiobookCloudFixture) = fixture.audiobookRows()
        .sortedBy { it.relativePath }
        .map { Triple(it.relativePath, it.fileName, it.contentHash) }

    private fun tenNewTracks() =
        (0 until 10).map { Triple(trackPath(it), cloudTrackName(it, of = 10), sha256(trackBytes(it)).toHexString()) }

    // -----------------------------------------------------------------------
    // P1: one backUp per book at a time
    // -----------------------------------------------------------------------

    @Test
    fun twoBackupsOfAReplacedBookEndWithExactlyTheTenNewTracksEachReservedOnce() = runTest {
        val fixture = AudiobookCloudFixture(this, trackCount = 10, cloudFiles = twelveOldRows())
        fixture.deletions.holdAt += "file-${trackPath(0)}"
        // The second call's space check (call 2) waits: it prepared while the first call's deletes wait.
        fixture.usage.heldCall = 2
        val transport = AudiobookTransport(fixture.store)
        val engine = fixture.engine(transport)

        launch { runCatching { engine.enqueueUpload(AB_SERVER, AB_BOOK, "audiobook", AB_ATTESTATION) } }
        advanceUntilIdle()
        launch { runCatching { engine.enqueueUpload(AB_SERVER, AB_BOOK, "audiobook", AB_ATTESTATION) } }
        advanceUntilIdle()
        fixture.deletions.release.complete(Unit)
        advanceUntilIdle()
        fixture.usage.release.complete(Unit)
        advanceUntilIdle()

        assertEquals(tenNewTracks(), allRows(fixture))
        assertEquals((0 until 10).map { trackPath(it) }, transport.reserved.sorted(), "reserved")
    }

    @Test
    fun aRemoveDuringAHeldReplacementFinishesOnceTheDeleteReturnsAndLeavesNothing() = runTest {
        val fixture = AudiobookCloudFixture(this, trackCount = 10, cloudFiles = twelveOldRows())
        fixture.deletions.holdAt += "file-${trackPath(0)}"
        val transport = AudiobookTransport(fixture.store)
        val engine = fixture.engine(transport)
        launch { runCatching { engine.enqueueUpload(AB_SERVER, AB_BOOK, "audiobook", AB_ATTESTATION) } }
        advanceUntilIdle()

        var removed = false
        launch { engine.deleteRemoteBackup(AB_SERVER, AB_BOOK, "audiobook"); removed = true }
        advanceUntilIdle()
        fixture.deletions.release.complete(Unit)
        advanceUntilIdle()

        assertTrue(removed, "Remove finished")
        assertEquals(emptyList(), transport.reserved, "reserved")
        assertEquals(emptyList(), fixture.audiobookRows(), "rows")
        // Only the user's stop stays (LA3s S6).
        assertEquals(listOf("stopped-$AB_BOOK"), fixture.transfers().map { it.transferId }, "transfers")
    }

    // -----------------------------------------------------------------------
    // P2: a cancel during a backUp stops it
    // -----------------------------------------------------------------------

    @Test
    fun aCancelAfterTheDeletesAndBeforeTheFirstEnqueueQueuesNothingAndKeepsTheCancelledRow() = runTest {
        val fixture = AudiobookCloudFixture(this, trackCount = 10, cloudFiles = twelveOldRows())
        val database = AfterDelete(fixture.files)
        val transport = AudiobookTransport(fixture.store)
        val engine = fixture.engine(transport, cloudFiles = database)
        // The user stops track 3 the moment the replacement's 12th delete returned.
        database.onDeleted = {
            if (fixture.deletions.deleted.size == 12) {
                database.onDeleted = null
                fixture.files.insertTransfer(upload(2, "pending"))
                engine.cancelTransfer("pending-2")
            }
        }

        runCatching { engine.enqueueUpload(AB_SERVER, AB_BOOK, "audiobook", AB_ATTESTATION) }
        advanceUntilIdle()

        assertEquals(12, fixture.deletions.deleted.size, "deleted")
        assertEquals(emptyList(), transport.reserved, "reserved")
        assertEquals(listOf("cancelled"), fixture.transfers().filter { it.relativePath == trackPath(2) }.map { it.state })
    }

    /** Runs [onDeleted] right after a delete of one of the book's Parrot Cloud rows was stored. */
    private class AfterDelete(private val inner: InMemoryCloudFilesDatabase) : CloudFilesDatabase by inner {
        var onDeleted: (suspend () -> Unit)? = null
        override suspend fun deleteFileState(libraryBookId: String, mediaType: String, relativePath: String) {
            inner.deleteFileState(libraryBookId, mediaType, relativePath)
            onDeleted?.invoke()
        }
        override suspend fun deleteFileStateUnlessStatus(libraryBookId: String, mediaType: String, relativePath: String, keptStatus: String) {
            inner.deleteFileStateUnlessStatus(libraryBookId, mediaType, relativePath, keptStatus)
            onDeleted?.invoke()
        }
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

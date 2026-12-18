package com.retro99.books.data.transfer

import com.retro99.books.data.CONTENT_HASH_ALGORITHM
import com.retro99.books.data.holdsWholeAudiobook
import com.retro99.books.data.sha256
import com.retro99.books.data.toHexString
import com.retro99.books.domain.LibraryAudiobookCloudState
import com.retro99.books.domain.ParrotCloudSpaceRefusedException
import com.retro99.database.api.cloudfiles.CloudFileTransferEntity
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * LA3b fix round 2 (docs/library-audiobooks-replace-plan.md, M1-M4): a 'deleting' row is not in
 * Parrot Cloud, whole means one version, a stop or Remove ends the replacement, space only for
 * what goes up.
 */
class LibraryAudiobookReplaceFix2Test {

    /** When the server's echo of a delete was stored here: after the import, as the applier stores it (now). */
    private val echoedAt = "2026-10-18T12:00:00Z"

    private fun oldTrack(index: Int, of: Int, sizeBytes: Long = 1) =
        cloudTrack(index, of = of).copy(contentHash = "old-$index", sizeBytes = sizeBytes)

    private fun newRows(fixture: AudiobookCloudFixture) = fixture.audiobookRows()
        .filter { it.status != "deleting" }
        .sortedBy { it.relativePath }
        .map { Triple(it.relativePath, it.fileName, it.contentHash) }

    private fun tenNewTracks() =
        (0 until 10).map { Triple(trackPath(it), cloudTrackName(it, of = 10), sha256(trackBytes(it)).toHexString()) }

    // -----------------------------------------------------------------------
    // M1: a 'deleting' row is not in Parrot Cloud
    // -----------------------------------------------------------------------

    @Test
    fun aReplacementWhoseDeletesComeBackAsDeletingFinishesAfterARestart() = runTest {
        val fixture = AudiobookCloudFixture(this, trackCount = 10, cloudFiles = (0 until 12).map { cloudTrack(it, of = 12) })
        // Track 1 cannot be queued: the same persisted state as a kill between the deletes and the upload.
        val track1 = fixture.store.files.remove("$AB_FOLDER/${trackName(0)}")!!
        val app = Job()
        runCatching { fixture.engine(job = app).enqueueUpload(AB_SERVER, AB_BOOK, "audiobook", AB_ATTESTATION) }
        advanceUntilIdle()
        app.cancel()
        runCurrent()
        fixture.store.files["$AB_FOLDER/${trackName(0)}"] = track1
        // The server's echo of the 12 deletes, stored the way the sync applier stores it.
        (0 until 12).forEach { fixture.files.upsertFileState(cloudTrack(it, of = 12).copy(status = "deleting", updatedAt = echoedAt)) }

        val transport = AudiobookTransport(fixture.store)
        val restarted = fixture.engine(transport)
        restarted.recoverPendingTransfers()
        advanceUntilIdle()

        assertEquals((0 until 10).map { trackPath(it) }, transport.reserved, "reserved after the restart")
        assertEquals(tenNewTracks(), newRows(fixture))
        assertEquals(
            LibraryAudiobookCloudState.InCloud(trackCount = 10, totalBytes = fixture.trackSizes.sum()),
            restarted.observeLibraryAudiobook(AB_SERVER, AB_BOOK).first(),
        )
    }

    @Test
    fun afterTheDeletingEchoTheBookIsInCloudAndBackUpIsNotRefused() = runTest {
        val fixture = AudiobookCloudFixture(this, trackCount = 10, cloudFiles = (0 until 12).map { cloudTrack(it, of = 12) })
        val engine = fixture.engine()
        engine.enqueueUpload(AB_SERVER, AB_BOOK, "audiobook", AB_ATTESTATION)
        advanceUntilIdle()
        // Tracks 11 and 12 come back as 'deleting' until the storage cleanup removes them.
        (10 until 12).forEach { fixture.files.upsertFileState(cloudTrack(it, of = 12).copy(status = "deleting", updatedAt = echoedAt)) }

        assertEquals(
            LibraryAudiobookCloudState.InCloud(trackCount = 10, totalBytes = fixture.trackSizes.sum()),
            engine.observeLibraryAudiobook(AB_SERVER, AB_BOOK).first(),
        )
        val backUp = runCatching { engine.enqueueUpload(AB_SERVER, AB_BOOK, "audiobook", AB_ATTESTATION) }
        advanceUntilIdle()

        assertTrue(backUp.isSuccess, "Back up after the echo: ${backUp.exceptionOrNull()}")
        assertEquals(tenNewTracks(), newRows(fixture))
    }

    @Test
    fun aDeletingRowIsNotCountedAsFreedSpace() = runTest {
        // Only the 'deleting' row is big enough to make room; it frees nothing that is not freed already.
        val big = (0 until 3).sumOf { trackBytes(it).size.toLong() }
        val oldRows = listOf(oldTrack(0, of = 3), oldTrack(1, of = 3), oldTrack(2, of = 3, sizeBytes = big).copy(status = "deleting"))
        val fixture = AudiobookCloudFixture(this, trackCount = 3, cloudFiles = oldRows, usage = FakeStorageUsage(availableBytes = 0))
        val transport = AudiobookTransport(fixture.store)

        val result = runCatching { fixture.engine(transport).enqueueUpload(AB_SERVER, AB_BOOK, "audiobook", AB_ATTESTATION) }
        advanceUntilIdle()

        assertEquals(emptyList(), fixture.deletions.deleted, "deleted")
        assertEquals(emptyList(), transport.reserved, "reserved")
        assertIs<ParrotCloudSpaceRefusedException>(result.exceptionOrNull())
    }

    // -----------------------------------------------------------------------
    // M2: whole means one version
    // -----------------------------------------------------------------------

    @Test
    fun twoVersionsTogetherAreNotWholeAndNotRestored() = runTest {
        val rows = (0 until 10).map { cloudTrack(it, of = 10) } + (10 until 12).map { cloudTrack(it, of = 12) }
        val fixture = AudiobookCloudFixture(this, trackCount = 12, onDevice = false, cloudFiles = rows)
        val downloads = AudiobookDownloads((0 until 12).associate { "file-${trackPath(it)}" to trackBytes(it) })
        val engine = fixture.engine(downloads = downloads)

        assertFalse(rows.holdsWholeAudiobook(12), "whole with two versions")
        assertFalse((0 until 11).map { cloudTrack(it, of = if (it < 10) 10 else null) }.holdsWholeAudiobook(10), "whole with a row above 10")
        runCatching { engine.enqueueDownload(AB_SERVER, AB_BOOK, "audiobook") }
        advanceUntilIdle()

        assertEquals(emptyList(), downloads.downloaded, "downloaded")
        assertNull(fixture.deviceFiles.getDeviceFile(AB_BOOK, "audiobook"))
        assertEquals(
            LibraryAudiobookCloudState.PartlyInCloud(tracksInCloud = 12, trackCount = 12),
            engine.observeLibraryAudiobook(AB_SERVER, AB_BOOK).first(),
        )
    }

    // -----------------------------------------------------------------------
    // M3: a stop or Remove ends the replacement
    // -----------------------------------------------------------------------

    /** Track 2 changed on this device; its old row's delete fails (offline), so the replacement's marker stays. */
    private suspend fun kotlinx.coroutines.test.TestScope.replacementLeftWithItsMarker(): AudiobookCloudFixture {
        val fixture = AudiobookCloudFixture(this, trackCount = 3, cloudFiles = listOf(cloudTrack(0, of = 3), oldTrack(1, of = 3)))
        fixture.files.insertTransfer(upload(0, "completed"))
        fixture.deletions.failAt += "file-${trackPath(1)}"
        runCatching { fixture.engine().enqueueUpload(AB_SERVER, AB_BOOK, "audiobook", AB_ATTESTATION) }
        advanceUntilIdle()
        fixture.deletions.failAt.clear()
        assertTrue(fixture.transfers().any { it.transferId == "replacing-$AB_BOOK" }, "the replacement's marker")
        return fixture
    }

    @Test
    fun aCancelDuringAReplacementKeepsTheBookStoppedAfterARestart() = runTest {
        val fixture = replacementLeftWithItsMarker()
        // Track 3 was still going up; the user stops it.
        fixture.files.insertTransfer(upload(2, "pending"))
        fixture.engine().cancelTransfer("pending-2")
        advanceUntilIdle()

        val transport = AudiobookTransport(fixture.store)
        fixture.engine(transport).recoverPendingTransfers()
        advanceUntilIdle()

        assertEquals(emptyList(), transport.reserved, "reserved after the restart")
        assertEquals(emptyList(), transport.uploaded, "uploaded after the restart")
        assertEquals(listOf("cancelled"), fixture.transfers().filter { it.relativePath == trackPath(2) }.map { it.state })
    }

    @Test
    fun aRemoveTheAppDiesInDuringAReplacementIsNotResumed() = runTest {
        val fixture = replacementLeftWithItsMarker()
        // Remove from Parrot Cloud; the app dies during its first delete.
        fixture.deletions.hangAt += "file-${trackPath(0)}"
        val app = Job()
        launch(app) { runCatching { fixture.engine(job = app).deleteRemoteBackup(AB_SERVER, AB_BOOK, "audiobook") } }
        advanceUntilIdle()
        app.cancel()
        runCurrent()
        fixture.deletions.hangAt.clear()

        val transport = AudiobookTransport(fixture.store)
        fixture.engine(transport).recoverPendingTransfers()
        advanceUntilIdle()

        assertEquals(emptyList(), transport.reserved, "reserved after the restart")
        assertEquals(emptyList(), transport.uploaded, "uploaded after the restart")
    }

    // -----------------------------------------------------------------------
    // M4: space only for what goes up
    // -----------------------------------------------------------------------

    @Test
    fun aStoppedBooksReplacementWithTooLittleSpaceStillDeletesTheOldRows() = runTest {
        val fixture = AudiobookCloudFixture(
            this,
            trackCount = 10,
            cloudFiles = (0 until 12).map { oldTrack(it, of = 12) },
            usage = FakeStorageUsage(availableBytes = 0),
        )
        (0 until 3).forEach { fixture.files.insertTransfer(upload(it, "completed")) }
        // The user stopped the old version's backup at track 4.
        fixture.files.insertTransfer(upload(3, "cancelled"))
        val transport = AudiobookTransport(fixture.store)
        val engine = fixture.engine(transport)

        engine.backUpReplacedAudiobook(AB_BOOK)
        advanceUntilIdle()

        assertEquals((0 until 12).map { "file-${trackPath(it)}" }, fixture.deletions.deleted, "deleted")
        assertEquals(emptyList(), transport.reserved, "reserved")
        assertEquals(LibraryAudiobookCloudState.NotInCloud, engine.observeLibraryAudiobook(AB_SERVER, AB_BOOK).first())
        assertEquals(listOf("cancelled"), fixture.transfers().filter { it.relativePath == trackPath(3) }.map { it.state })
    }

    @Test
    fun aReplacementThatFitsOnlyWithAPendingRowsBytesIsRefusedAndDeletesNothing() = runTest {
        val big = (0 until 3).sumOf { trackBytes(it).size.toLong() }
        val oldRows = listOf(oldTrack(0, of = 3), oldTrack(1, of = 3), oldTrack(2, of = 3, sizeBytes = big).copy(status = "pending"))
        val fixture = AudiobookCloudFixture(this, trackCount = 3, cloudFiles = oldRows, usage = FakeStorageUsage(availableBytes = 0))
        val transport = AudiobookTransport(fixture.store)

        val result = runCatching { fixture.engine(transport).enqueueUpload(AB_SERVER, AB_BOOK, "audiobook", AB_ATTESTATION) }
        advanceUntilIdle()

        assertEquals(emptyList(), fixture.deletions.deleted, "deleted")
        assertEquals(emptyList(), transport.reserved, "reserved")
        assertIs<ParrotCloudSpaceRefusedException>(result.exceptionOrNull())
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
        bytesTransferred = if (state == "completed") trackBytes(index).size.toLong() else 0,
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
        createdAt = "2026-09-01T00:00:00Z",
        updatedAt = "2026-09-01T00:00:00Z",
    )
}

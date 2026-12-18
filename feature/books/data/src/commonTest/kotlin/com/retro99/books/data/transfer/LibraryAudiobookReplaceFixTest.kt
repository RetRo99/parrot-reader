package com.retro99.books.data.transfer

import com.retro99.books.data.CONTENT_HASH_ALGORITHM
import com.retro99.books.data.sha256
import com.retro99.books.data.toHexString
import com.retro99.books.domain.BookFileTransferRejectedException
import com.retro99.books.domain.LibraryAudiobookCloudState
import com.retro99.books.domain.ParrotCloudSpaceRefusedException
import com.retro99.database.api.cloudfiles.CloudBookFileEntity
import com.retro99.database.api.cloudfiles.CloudFileTransferEntity
import com.retro99.database.api.library.DeviceFileEntity
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * LA3b fix round (docs/library-audiobooks-replace-plan.md, K1-K5): only the newest import
 * deletes, a replacement always finishes, space first, the replace trigger in the background,
 * counts of distinct track numbers.
 */
class LibraryAudiobookReplaceFixTest {

    private val newer = "2026-10-05T00:00:00Z"

    /** Track [index] of an older version of the book: other bytes, [of] tracks. */
    private fun oldTrack(index: Int, of: Int, sizeBytes: Long = 1) =
        cloudTrack(index, of = of).copy(contentHash = "old-$index", sizeBytes = sizeBytes)

    // -----------------------------------------------------------------------
    // K1: only the newest import deletes
    // -----------------------------------------------------------------------

    @Test
    fun aDeviceWithARestoredCopyDeletesAndUploadsNothingAfterAnotherDeviceReplacedIt() = runTest {
        // B restored 12 tracks from Parrot Cloud; A replaced the book with 10 and backed it up.
        val aRows = (0 until 10).map { cloudTrack(it, of = 10) }
        val fixture = AudiobookCloudFixture(
            this,
            trackCount = 12,
            cloudFiles = aRows,
            origin = DeviceFileEntity.ORIGIN_CLOUD_DOWNLOAD,
        )
        // B had backed up tracks 1-5 before (the restart resume has a book to go on with).
        (0 until 5).forEach { fixture.files.insertTransfer(upload(it, "completed")) }
        val transport = AudiobookTransport(fixture.store)
        val engine = fixture.engine(transport)

        // Back up (and auto-backup, which queues through StartBookFileUploadUseCase into the same enqueueUpload).
        val backUp = runCatching { engine.enqueueUpload(AB_SERVER, AB_BOOK, "audiobook", AB_ATTESTATION) }
        advanceUntilIdle()
        assertEquals(emptyList(), fixture.deletions.deleted, "deleted by Back up")
        assertEquals(emptyList(), transport.reserved, "reserved by Back up")
        val refusal = assertIs<BookFileTransferRejectedException>(backUp.exceptionOrNull())
        assertEquals("file_exists", refusal.reason)

        // The restart resume.
        val restartTransport = AudiobookTransport(fixture.store)
        fixture.engine(restartTransport).recoverPendingTransfers()
        advanceUntilIdle()
        assertEquals(emptyList(), fixture.deletions.deleted, "deleted by the restart")
        assertEquals(emptyList(), restartTransport.reserved, "reserved by the restart")

        assertEquals(aRows, fixture.audiobookRows().sortedBy { it.relativePath })
        assertEquals(
            LibraryAudiobookCloudState.PartlyInCloud(tracksInCloud = 10, trackCount = 12),
            engine.observeLibraryAudiobook(AB_SERVER, AB_BOOK).first(),
        )
    }

    @Test
    fun theOlderImportDeletesNothingOfTheNewerImportsRowsAlsoWhileTheyUpload() = runTest {
        // The other device imported its 10 tracks after this one's 12: its rows are newer, the last still going up.
        val newerRows = (0 until 9).map { cloudTrack(it, of = 10).copy(updatedAt = newer) } +
            cloudTrack(9, of = 10, status = "pending").copy(updatedAt = newer)
        val fixture = AudiobookCloudFixture(this, trackCount = 12, cloudFiles = newerRows)
        (0 until 12).forEach { fixture.files.insertTransfer(upload(it, "completed")) }
        val transport = AudiobookTransport(fixture.store)
        val engine = fixture.engine(transport)

        runCatching { engine.enqueueUpload(AB_SERVER, AB_BOOK, "audiobook", AB_ATTESTATION) }
        engine.backUpReplacedAudiobook(AB_BOOK)
        advanceUntilIdle()
        fixture.engine(transport).recoverPendingTransfers()
        advanceUntilIdle()

        assertEquals(emptyList(), fixture.deletions.deleted, "deleted")
        assertEquals(emptyList(), transport.reserved, "reserved")
        assertEquals(newerRows, fixture.audiobookRows().sortedBy { it.relativePath })
    }

    @Test
    fun theNewerImportReplacesTheOlderImportsRows() = runTest {
        // The other device's 12 rows were stored here on 2026-10-05; this device imported its 10 on 2026-10-10.
        val fixture = AudiobookCloudFixture(
            this,
            trackCount = 10,
            cloudFiles = (0 until 12).map { cloudTrack(it, of = 12).copy(updatedAt = newer) },
            importedAt = "2026-10-10T00:00:00Z",
        )
        val engine = fixture.engine()

        engine.enqueueUpload(AB_SERVER, AB_BOOK, "audiobook", AB_ATTESTATION)
        advanceUntilIdle()

        assertEquals(
            (0 until 10).map { trackPath(it) to cloudTrackName(it, of = 10) },
            fixture.audiobookRows().sortedBy { it.relativePath }.map { it.relativePath to it.fileName },
        )
    }

    // -----------------------------------------------------------------------
    // K2: a replacement always finishes
    // -----------------------------------------------------------------------

    /** Parrot Cloud holds 3 tracks of an older version; this device's 2 replace them (3 deletes). */
    private fun replacedThreeWithTwo(scope: TestScope) =
        AudiobookCloudFixture(scope, trackCount = 2, cloudFiles = (0 until 3).map { oldTrack(it, of = 3) })

    private suspend fun TestScope.assertTheRestartFinishes(fixture: AudiobookCloudFixture) {
        val transport = AudiobookTransport(fixture.store)
        val restarted = fixture.engine(transport)
        restarted.recoverPendingTransfers()
        advanceUntilIdle()

        assertTrue(transport.reserved.isNotEmpty(), "reserved after the restart: ${transport.reserved}")
        assertEquals(
            (0 until 2).map { Triple(trackPath(it), cloudTrackName(it, of = 2), sha256(trackBytes(it)).toHexString()) },
            fixture.audiobookRows().sortedBy { it.relativePath }.map { Triple(it.relativePath, it.fileName, it.contentHash) },
        )
        assertTrue(fixture.audiobookRows().all { it.status == "available" })
        assertEquals(
            LibraryAudiobookCloudState.InCloud(trackCount = 2, totalBytes = fixture.trackSizes.sum()),
            restarted.observeLibraryAudiobook(AB_SERVER, AB_BOOK).first(),
        )
    }

    @Test
    fun theAppDiesAfterTheFirstOfThreeDeletesAndTheNextStartFinishesTheReplacement() = runTest {
        val fixture = replacedThreeWithTwo(this)
        fixture.deletions.hangAt += "file-${trackPath(1)}"
        val app = Job()
        launch(app) { runCatching { fixture.engine(job = app).enqueueUpload(AB_SERVER, AB_BOOK, "audiobook", AB_ATTESTATION) } }
        advanceUntilIdle()
        assertEquals(listOf("file-${trackPath(0)}"), fixture.deletions.deleted)
        app.cancel()
        runCurrent()
        fixture.deletions.hangAt.clear()

        assertTheRestartFinishes(fixture)
    }

    @Test
    fun theAppDiesAfterTheDeletesBeforeTheFirstUploadAndTheNextStartFinishesTheReplacement() = runTest {
        val fixture = replacedThreeWithTwo(this)
        // Track 1 cannot be queued: the same persisted state as a kill between the deletes and the upload.
        val track1 = fixture.store.files.remove("$AB_FOLDER/${trackName(0)}")!!
        val app = Job()
        runCatching { fixture.engine(job = app).enqueueUpload(AB_SERVER, AB_BOOK, "audiobook", AB_ATTESTATION) }
        advanceUntilIdle()
        assertEquals(emptyList(), fixture.audiobookRows(), "rows after the deletes")
        app.cancel()
        runCurrent()
        fixture.store.files["$AB_FOLDER/${trackName(0)}"] = track1

        assertTheRestartFinishes(fixture)
    }

    @Test
    fun theAppDiesBetweenTwoTracksAndTheNextStartFinishesTheReplacement() = runTest {
        val fixture = replacedThreeWithTwo(this)
        // Track 2 is never queued: the app died between tracks 1 and 2.
        val track2 = fixture.store.files.remove("$AB_FOLDER/${trackName(1)}")!!
        val app = Job()
        fixture.engine(job = app).enqueueUpload(AB_SERVER, AB_BOOK, "audiobook", AB_ATTESTATION)
        advanceUntilIdle()
        app.cancel()
        runCurrent()
        fixture.store.files["$AB_FOLDER/${trackName(1)}"] = track2

        assertTheRestartFinishes(fixture)
    }

    // -----------------------------------------------------------------------
    // K3: space first
    // -----------------------------------------------------------------------

    @Test
    fun aReplacementRefusedForSpaceDeletesNothing() = runTest {
        // The old rows free 3 bytes; the new tracks need far more.
        val oldRows = (0 until 3).map { oldTrack(it, of = 3) }
        val fixture = AudiobookCloudFixture(this, trackCount = 3, cloudFiles = oldRows, usage = FakeStorageUsage(availableBytes = 0))
        val transport = AudiobookTransport(fixture.store)

        val result = runCatching { fixture.engine(transport).enqueueUpload(AB_SERVER, AB_BOOK, "audiobook", AB_ATTESTATION) }
        advanceUntilIdle()

        assertEquals(emptyList(), fixture.deletions.deleted, "deleted")
        assertEquals(oldRows, fixture.audiobookRows().sortedBy { it.relativePath })
        assertEquals(emptyList(), transport.reserved, "reserved")
        assertIs<ParrotCloudSpaceRefusedException>(result.exceptionOrNull())
    }

    @Test
    fun aReplacementThatFitsOnlyBecauseOfTheFreedBytesGoesAhead() = runTest {
        // Nothing free, but the old rows are exactly as big as the new tracks.
        val oldRows = (0 until 3).map { oldTrack(it, of = 3, sizeBytes = trackBytes(it).size.toLong()) }
        val fixture = AudiobookCloudFixture(this, trackCount = 3, cloudFiles = oldRows, usage = FakeStorageUsage(availableBytes = 0))
        val transport = AudiobookTransport(fixture.store)

        val result = runCatching { fixture.engine(transport).enqueueUpload(AB_SERVER, AB_BOOK, "audiobook", AB_ATTESTATION) }
        advanceUntilIdle()

        assertEquals((0 until 3).map { trackPath(it) }, transport.reserved, "reserved")
        assertTrue(result.isSuccess, "refused: ${result.exceptionOrNull()}")
        assertEquals(
            (0 until 3).map { sha256(trackBytes(it)).toHexString() },
            fixture.audiobookRows().sortedBy { it.relativePath }.map { it.contentHash },
        )
    }

    // -----------------------------------------------------------------------
    // K4: the replace trigger runs in the background
    // -----------------------------------------------------------------------

    @Test
    fun theImportReturnsWithoutWaitingOnAHangingDelete() = runTest {
        val fixture = AudiobookCloudFixture(this, trackCount = 10, cloudFiles = (0 until 12).map { cloudTrack(it, of = 12) })
        (0 until 12).forEach { fixture.files.insertTransfer(upload(it, "completed")) }
        fixture.deletions.hangAt += "file-${trackPath(0)}"
        val app = Job()
        val engine = fixture.engine(job = app)

        // What StagedAudiobookImporter calls after a replace.
        val call = async { engine.backUpReplacedAudiobook(AB_BOOK) }
        runCurrent()

        assertTrue(call.isCompleted, "the trigger returned while the delete hangs")
        app.cancel()
    }

    @Test
    fun aStoppedBooksReplacementDeletesTheOldRowsAndUploadsNothing() = runTest {
        val fixture = AudiobookCloudFixture(this, trackCount = 10, cloudFiles = (0 until 12).map { cloudTrack(it, of = 12) })
        (0 until 3).forEach { fixture.files.insertTransfer(upload(it, "completed")) }
        // The user stopped the old version's backup at track 4.
        fixture.files.insertTransfer(upload(3, "cancelled"))
        val transport = AudiobookTransport(fixture.store)

        fixture.engine(transport).backUpReplacedAudiobook(AB_BOOK)
        advanceUntilIdle()
        fixture.engine(transport).recoverPendingTransfers()
        advanceUntilIdle()

        assertEquals(emptyList(), transport.reserved, "reserved")
        assertEquals(emptyList(), fixture.audiobookRows(), "old rows left")
        assertEquals(listOf("cancelled"), fixture.transfers().filter { it.relativePath == trackPath(3) }.map { it.state })
    }

    @Test
    fun aRemovedBooksReplacementUploadsNothing() = runTest {
        // Removed from Parrot Cloud: no rows left, the old finished transfers still here.
        val fixture = AudiobookCloudFixture(this, trackCount = 10)
        (0 until 12).forEach { fixture.files.insertTransfer(upload(it, "completed")) }
        val transport = AudiobookTransport(fixture.store)

        fixture.engine(transport).backUpReplacedAudiobook(AB_BOOK)
        advanceUntilIdle()
        fixture.engine(transport).recoverPendingTransfers()
        advanceUntilIdle()

        assertEquals(emptyList(), transport.reserved, "reserved")
        assertEquals(emptyList(), fixture.deletions.deleted, "deleted")
    }

    // -----------------------------------------------------------------------
    // K5: distinct track numbers
    // -----------------------------------------------------------------------

    @Test
    fun twoRowsOfNumber4OutOf4TracksShowACountOf4() = runTest {
        val m4a: CloudBookFileEntity = cloudTrack(3, of = 4).copy(
            cloudBookFileId = "file-${trackPath(3, "m4a")}",
            relativePath = trackPath(3, "m4a"),
            fileName = "0004-of-0004.m4a",
        )
        val fixture = AudiobookCloudFixture(
            this,
            trackCount = 4,
            onDevice = false,
            cloudFiles = (0 until 4).map { cloudTrack(it, of = 4) } + m4a,
        )

        assertEquals(
            LibraryAudiobookCloudState.PartlyInCloud(tracksInCloud = 4, trackCount = 4),
            fixture.engine().observeLibraryAudiobook(AB_SERVER, AB_BOOK).first(),
        )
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

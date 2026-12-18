package com.retro99.books.data.transfer

import com.retro99.books.data.CONTENT_HASH_ALGORITHM
import com.retro99.books.data.sha256
import com.retro99.books.data.toHexString
import com.retro99.books.domain.LibraryAudiobookCloudState
import com.retro99.books.domain.ParrotCloudSpaceRefusedException
import com.retro99.database.api.cloudfiles.CloudFileTransferEntity
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * A library audiobook backs up to Parrot Cloud track by track through the engine's own
 * auxiliary upload path, driven through the same `enqueueUpload` every entry point calls.
 */
class LibraryAudiobookBackupTest {

    // -----------------------------------------------------------------------
    // Upload order
    // -----------------------------------------------------------------------

    @Test
    fun tracksGoUpOneAtATimeInTrackOrderWithTheirOwnPaths() = runTest {
        val fixture = AudiobookCloudFixture(this, trackCount = 4)
        val transport = AudiobookTransport(fixture.store)
        val engine = fixture.engine(transport)

        engine.enqueueUpload(AB_SERVER, AB_BOOK, "audiobook", AB_ATTESTATION)
        advanceUntilIdle()

        val paths = (0 until 4).map { trackPath(it) }
        assertEquals(paths, transport.reserved)
        assertEquals(paths, transport.uploaded)
        assertEquals(paths, transport.finalized)
        assertEquals(List(4) { "audiobook" }, transport.reservedMediaTypes)
        assertEquals(paths, fixture.audiobookRows().filter { it.status == "available" }.map { it.relativePath }.sorted())
    }

    @Test
    fun theNextTrackIsNotReservedBeforeTheOneBeforeItFinished() = runTest {
        val fixture = AudiobookCloudFixture(this, trackCount = 3)
        val transport = AudiobookTransport(fixture.store, hangUploadAt = setOf(trackPath(1)))
        val engine = fixture.engine(transport)

        engine.enqueueUpload(AB_SERVER, AB_BOOK, "audiobook", AB_ATTESTATION)
        advanceUntilIdle()

        assertEquals(listOf(trackPath(0), trackPath(1)), transport.reserved)
        assertEquals(
            LibraryAudiobookCloudState.Uploading(
                track = 2,
                trackCount = 3,
                bytesTransferred = fixture.trackSizes[0] + 1,
                totalBytes = fixture.trackSizes.sum(),
            ),
            engine.observeLibraryAudiobook(AB_SERVER, AB_BOOK).first(),
        )
    }

    @Test
    fun oneAttestationIsSentWithEveryTrack() = runTest {
        val fixture = AudiobookCloudFixture(this, trackCount = 3)
        val transport = AudiobookTransport(fixture.store)

        fixture.engine(transport).enqueueUpload(AB_SERVER, AB_BOOK, "audiobook", AB_ATTESTATION)
        advanceUntilIdle()

        assertEquals(List(3) { AB_ATTESTATION }, transport.attestations)
    }

    @Test
    fun noAudiobookRowWithAnEmptyPathIsEverMade() = runTest {
        val fixture = AudiobookCloudFixture(this, trackCount = 2)
        val transport = AudiobookTransport(fixture.store)

        fixture.engine(transport).enqueueUpload(AB_SERVER, AB_BOOK, "audiobook", AB_ATTESTATION)
        advanceUntilIdle()

        assertTrue(transport.reserved.none { it.isEmpty() })
        assertTrue(fixture.transfers().none { it.mediaType == "audiobook" && it.relativePath.isEmpty() })
        assertTrue(fixture.audiobookRows().none { it.relativePath.isEmpty() })
    }

    @Test
    fun theTracksOwnBytesAndHashesGoUp() = runTest {
        val fixture = AudiobookCloudFixture(this, trackCount = 2)

        fixture.engine().enqueueUpload(AB_SERVER, AB_BOOK, "audiobook", AB_ATTESTATION)
        advanceUntilIdle()

        val second = fixture.transfers().single { it.relativePath == trackPath(1) }
        assertEquals("$AB_FOLDER/${trackName(1)}", second.sourcePath)
        assertEquals(sha256(trackBytes(1)).toHexString(), second.contentHash)
        assertEquals(CONTENT_HASH_ALGORITHM, second.contentHashAlgorithm)
        assertEquals("completed", second.state)
    }

    @Test
    fun metadataMustSyncFirstAndNothingIsReservedUntilItHas() = runTest {
        val fixture = AudiobookCloudFixture(this, remoteRevision = null)
        val transport = AudiobookTransport(fixture.store)

        val error = assertFailsWith<IllegalStateException> {
            fixture.engine(transport).enqueueUpload(AB_SERVER, AB_BOOK, "audiobook", AB_ATTESTATION)
        }
        advanceUntilIdle()

        assertEquals("Book metadata must sync before its file can be backed up", error.message)
        assertTrue(transport.reserved.isEmpty())
        assertEquals(0, fixture.usage.calls)
    }

    @Test
    fun aBackedUpBookIsInParrotCloud() = runTest {
        val fixture = AudiobookCloudFixture(this, trackCount = 3)
        val engine = fixture.engine()

        engine.enqueueUpload(AB_SERVER, AB_BOOK, "audiobook", AB_ATTESTATION)
        advanceUntilIdle()

        assertEquals(
            LibraryAudiobookCloudState.InCloud(trackCount = 3, totalBytes = fixture.trackSizes.sum()),
            engine.observeLibraryAudiobook(AB_SERVER, AB_BOOK).first(),
        )
    }

    // -----------------------------------------------------------------------
    // Space
    // -----------------------------------------------------------------------

    @Test
    fun aBookThatDoesNotFitIsRefusedBeforeAnyReserveWithBothSizes() = runTest {
        val fixture = AudiobookCloudFixture(this, trackCount = 3, usage = FakeStorageUsage(availableBytes = 10))
        val transport = AudiobookTransport(fixture.store)
        val engine = fixture.engine(transport)

        val refusal = assertFailsWith<ParrotCloudSpaceRefusedException> {
            engine.enqueueUpload(AB_SERVER, AB_BOOK, "audiobook", AB_ATTESTATION)
        }
        advanceUntilIdle()

        assertEquals(fixture.trackSizes.sum(), refusal.neededBytes)
        assertEquals(10L, refusal.freeBytes)
        assertEquals("quota_exceeded", refusal.reason)
        assertTrue(transport.reserved.isEmpty())
        assertTrue(fixture.transfers().isEmpty())
        assertEquals(
            LibraryAudiobookCloudState.NotEnoughSpace(neededBytes = fixture.trackSizes.sum(), freeBytes = 10),
            engine.observeLibraryAudiobook(AB_SERVER, AB_BOOK).first(),
        )
        // The book stays on this device.
        assertEquals(AB_FOLDER, fixture.deviceFiles.getDeviceFile(AB_BOOK, "audiobook")?.filePath)
    }

    @Test
    fun aBookThatFitsExactlyGoes() = runTest {
        val fixture = AudiobookCloudFixture(this, trackCount = 3)
        fixture.usage.availableBytes = fixture.trackSizes.sum()
        val transport = AudiobookTransport(fixture.store)

        fixture.engine(transport).enqueueUpload(AB_SERVER, AB_BOOK, "audiobook", AB_ATTESTATION)
        advanceUntilIdle()

        assertEquals(1, fixture.usage.calls)
        assertEquals(3, transport.finalized.size)
    }

    @Test
    fun onlyTheTracksNotYetInParrotCloudAreCounted() = runTest {
        val fixture = AudiobookCloudFixture(
            this,
            trackCount = 3,
            cloudFiles = listOf(cloudTrack(0)),
        )
        fixture.usage.availableBytes = fixture.trackSizes[1] + fixture.trackSizes[2]
        val transport = AudiobookTransport(fixture.store)

        fixture.engine(transport).enqueueUpload(AB_SERVER, AB_BOOK, "audiobook", AB_ATTESTATION)
        advanceUntilIdle()

        assertEquals(listOf(trackPath(1), trackPath(2)), transport.reserved)
    }

    // -----------------------------------------------------------------------
    // Partly in Parrot Cloud, Resume, Remove
    // -----------------------------------------------------------------------

    @Test
    fun aQuotaRefusalAtTrackKLeavesTheTracksBeforeItAndSaysPartly() = runTest {
        val fixture = AudiobookCloudFixture(this, trackCount = 4)
        val transport = AudiobookTransport(fixture.store, refuseQuotaAt = setOf(trackPath(2)))
        val engine = fixture.engine(transport)

        engine.enqueueUpload(AB_SERVER, AB_BOOK, "audiobook", AB_ATTESTATION)
        advanceUntilIdle()

        assertEquals(listOf(trackPath(0), trackPath(1), trackPath(2)), transport.reserved)
        assertEquals(
            listOf(trackPath(0), trackPath(1)),
            fixture.audiobookRows().filter { it.status == "available" }.map { it.relativePath }.sorted(),
        )
        assertEquals(
            LibraryAudiobookCloudState.PartlyInCloud(tracksInCloud = 2, trackCount = 4),
            engine.observeLibraryAudiobook(AB_SERVER, AB_BOOK).first(),
        )
    }

    @Test
    fun resumeContinuesAtTheRefusedTrack() = runTest {
        val fixture = AudiobookCloudFixture(this, trackCount = 4)
        fixture.engine(AudiobookTransport(fixture.store, refuseQuotaAt = setOf(trackPath(2))))
            .enqueueUpload(AB_SERVER, AB_BOOK, "audiobook", AB_ATTESTATION)
        advanceUntilIdle()

        val transport = AudiobookTransport(fixture.store)
        val engine = fixture.engine(transport)
        engine.enqueueUpload(AB_SERVER, AB_BOOK, "audiobook", AB_ATTESTATION)
        advanceUntilIdle()

        assertEquals(listOf(trackPath(2), trackPath(3)), transport.reserved)
        assertEquals(
            LibraryAudiobookCloudState.InCloud(trackCount = 4, totalBytes = fixture.trackSizes.sum()),
            engine.observeLibraryAudiobook(AB_SERVER, AB_BOOK).first(),
        )
    }

    @Test
    fun retryingTheRefusedTrackResumesTheBook() = runTest {
        val fixture = AudiobookCloudFixture(this, trackCount = 3)
        val first = fixture.engine(AudiobookTransport(fixture.store, refuseQuotaAt = setOf(trackPath(1))))
        first.enqueueUpload(AB_SERVER, AB_BOOK, "audiobook", AB_ATTESTATION)
        advanceUntilIdle()
        val failed = fixture.transfers().single { it.state == "failed" }

        val transport = AudiobookTransport(fixture.store)
        val engine = fixture.engine(transport)
        engine.retry(failed.transferId)
        advanceUntilIdle()

        assertEquals(listOf(trackPath(1), trackPath(2)), transport.reserved)
        assertEquals(3, fixture.audiobookRows().count { it.status == "available" })
    }

    @Test
    fun removeDeletesEveryTrackRow() = runTest {
        val fixture = AudiobookCloudFixture(this, trackCount = 4)
        val engine = fixture.engine(AudiobookTransport(fixture.store, refuseQuotaAt = setOf(trackPath(3))))
        engine.enqueueUpload(AB_SERVER, AB_BOOK, "audiobook", AB_ATTESTATION)
        advanceUntilIdle()

        engine.deleteRemoteBackup(AB_SERVER, AB_BOOK, "audiobook")
        advanceUntilIdle()

        assertEquals(
            (0 until 3).map { "file-${trackPath(it)}" }.sorted(),
            fixture.deletions.deleted.sorted(),
        )
        assertTrue(fixture.audiobookRows().isEmpty())
        // Its upload transfers go too, so nothing resumes it after a restart; only the stop stays (LA3s S6).
        assertTrue(fixture.transfers().none { it.mediaType == "audiobook" && it.transferId != "stopped-$AB_BOOK" })
        assertEquals(
            LibraryAudiobookCloudState.NotInCloud,
            engine.observeLibraryAudiobook(AB_SERVER, AB_BOOK).first(),
        )
    }

    // -----------------------------------------------------------------------
    // Restart mid-book
    // -----------------------------------------------------------------------

    @Test
    fun aRestartMidTrackResumesAndNoFinishedTrackGoesTwice() = runTest {
        val fixture = AudiobookCloudFixture(this, trackCount = 4)
        val app = Job()
        fixture.engine(AudiobookTransport(fixture.store, hangUploadAt = setOf(trackPath(1))), job = app)
            .enqueueUpload(AB_SERVER, AB_BOOK, "audiobook", AB_ATTESTATION)
        advanceUntilIdle()
        app.cancel() // the app is killed with track 2 in flight
        runCurrent()

        val transport = AudiobookTransport(fixture.store)
        fixture.engine(transport).recoverPendingTransfers()
        advanceUntilIdle()

        assertEquals(listOf(trackPath(1), trackPath(2), trackPath(3)), transport.reserved)
        assertEquals(listOf(trackPath(1), trackPath(2), trackPath(3)), transport.uploaded)
        assertEquals(4, fixture.audiobookRows().count { it.status == "available" })
    }

    @Test
    fun aRestartBetweenTwoTracksGoesOnWithTheNext() = runTest {
        val fixture = AudiobookCloudFixture(this, trackCount = 3, cloudFiles = listOf(cloudTrack(0)))
        // Track 1 finished before the app died; track 2 was never enqueued.
        fixture.files.insertTransfer(completedUpload(0))

        val transport = AudiobookTransport(fixture.store)
        fixture.engine(transport).recoverPendingTransfers()
        advanceUntilIdle()

        assertEquals(listOf(trackPath(1), trackPath(2)), transport.reserved)
        assertEquals(List(2) { AB_ATTESTATION }, transport.attestations)
    }

    @Test
    fun aRestartDoesNotResumeABookThatWasRefused() = runTest {
        val fixture = AudiobookCloudFixture(this, trackCount = 3)
        fixture.engine(AudiobookTransport(fixture.store, refuseQuotaAt = setOf(trackPath(1))))
            .enqueueUpload(AB_SERVER, AB_BOOK, "audiobook", AB_ATTESTATION)
        advanceUntilIdle()

        val transport = AudiobookTransport(fixture.store)
        fixture.engine(transport).recoverPendingTransfers()
        advanceUntilIdle()

        assertTrue(transport.reserved.isEmpty())
    }

    // -----------------------------------------------------------------------
    // A book with both an EPUB and an audiobook
    // -----------------------------------------------------------------------

    @Test
    fun backUpAllTakesTheEpubAndEveryTrack() = runTest {
        val fixture = AudiobookCloudFixture(this, trackCount = 2, withEpub = true)
        val transport = AudiobookTransport(fixture.store)

        val result = fixture.engine(transport).backupAll(AB_SERVER, AB_ATTESTATION)
        advanceUntilIdle()

        assertEquals(0, result.failedCount)
        assertEquals(listOf("", trackPath(0), trackPath(1)), transport.reserved.sorted())
        val epub = fixture.transfers().single { it.mediaType == "ebook" }
        // The EPUB goes exactly as before: its own empty-path slot, its device file as source.
        assertEquals("", epub.relativePath)
        assertEquals(null, epub.sourcePath)
        assertEquals(sha256(fixture.epubBytes).toHexString(), epub.contentHash)
        assertEquals("completed", epub.state)
    }

    @Test
    fun anEpubBackupOfABookWithAnAudiobookIsUnchanged() = runTest {
        val fixture = AudiobookCloudFixture(this, trackCount = 2, withEpub = true)
        val transport = AudiobookTransport(fixture.store)

        fixture.engine(transport).enqueueUpload(AB_SERVER, AB_BOOK, "ebook", AB_ATTESTATION)
        advanceUntilIdle()

        assertEquals(listOf(""), transport.reserved)
        assertEquals(listOf("ebook"), transport.reservedMediaTypes)
        assertEquals(0, fixture.usage.calls)
    }

    private fun completedUpload(index: Int) = CloudFileTransferEntity(
        transferId = "done-$index",
        serverId = AB_SERVER,
        direction = "upload",
        libraryBookId = AB_BOOK,
        cloudBookFileId = "file-${trackPath(index)}",
        mediaType = "audiobook",
        stagingPath = null,
        sizeBytes = trackBytes(index).size.toLong(),
        bytesTransferred = trackBytes(index).size.toLong(),
        contentHash = sha256(trackBytes(index)).toHexString(),
        contentHashAlgorithm = CONTENT_HASH_ALGORITHM,
        uploadId = "upload-${trackPath(index)}",
        storagePath = null,
        tusUploadUrl = null,
        tusExpiresAt = null,
        rightsAttestation = Json.encodeToString(AB_ATTESTATION),
        relativePath = trackPath(index),
        sourcePath = "$AB_FOLDER/${trackName(index)}",
        state = "completed",
        attemptCount = 0,
        nextAttemptAt = null,
        lastError = null,
        createdAt = "2026-10-18T00:00:00Z",
        updatedAt = "2026-10-18T00:00:00Z",
    )
}

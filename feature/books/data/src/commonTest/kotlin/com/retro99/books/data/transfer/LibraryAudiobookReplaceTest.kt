package com.retro99.books.data.transfer

import com.retro99.books.data.CONTENT_HASH_ALGORITHM
import com.retro99.books.data.holdsWholeAudiobook
import com.retro99.books.data.sha256
import com.retro99.books.data.toHexString
import com.retro99.books.domain.LibraryAudiobookCloudState
import com.retro99.database.api.cloudfiles.CloudFileTransferEntity
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * LA3b (docs/library-audiobooks-replace-plan.md): Parrot Cloud matches this device's audiobook,
 * also after a replace (H1); never whole with two rows of one number (H2); a book started again
 * resumes after a restart (H3).
 */
class LibraryAudiobookReplaceTest {

    private fun downloadsFor(trackCount: Int) = AudiobookDownloads(
        bytesByFileId = (0 until trackCount).associate { "file-${trackPath(it)}" to trackBytes(it) },
    )

    /** This device holds 10 tracks; Parrot Cloud still holds the 12 of the book before the replace. */
    private fun replacedTwelveWithTen(scope: kotlinx.coroutines.test.TestScope) = AudiobookCloudFixture(
        scope,
        trackCount = 10,
        cloudFiles = (0 until 12).map { cloudTrack(it, of = 12) },
    )

    // -----------------------------------------------------------------------
    // H1: Parrot Cloud matches this device
    // -----------------------------------------------------------------------

    @Test
    fun aTwelveTrackBookReplacedWithTenHoldsExactlyTheTenAfterTheBackup() = runTest {
        val fixture = replacedTwelveWithTen(this)
        val engine = fixture.engine()

        engine.enqueueUpload(AB_SERVER, AB_BOOK, "audiobook", AB_ATTESTATION)
        advanceUntilIdle()

        val rows = fixture.audiobookRows().sortedBy { it.relativePath }
        assertEquals((0 until 10).map { trackPath(it) to cloudTrackName(it, of = 10) }, rows.map { it.relativePath to it.fileName })
        assertTrue(rows.all { it.status == "available" })
        assertEquals(
            LibraryAudiobookCloudState.InCloud(trackCount = 10, totalBytes = fixture.trackSizes.sum()),
            engine.observeLibraryAudiobook(AB_SERVER, AB_BOOK).first(),
        )

        // A second device sees a whole book of 10 and restores it.
        val second = AudiobookCloudFixture(this, trackCount = 10, onDevice = false, cloudFiles = rows)
        val downloads = downloadsFor(10)
        val other = second.engine(downloads = downloads)
        assertEquals(
            LibraryAudiobookCloudState.InCloud(trackCount = 10, totalBytes = fixture.trackSizes.sum()),
            other.observeLibraryAudiobook(AB_SERVER, AB_BOOK).first(),
        )
        other.enqueueDownload(AB_SERVER, AB_BOOK, "audiobook")
        advanceUntilIdle()
        assertEquals((0 until 10).map { "file-${trackPath(it)}" }, downloads.downloaded)
    }

    @Test
    fun aReplacedTrackWithNewBytesIsUploadedNotStuck() = runTest {
        val fixture = AudiobookCloudFixture(
            this,
            trackCount = 3,
            cloudFiles = listOf(
                cloudTrack(0, of = 3),
                cloudTrack(1, of = 3).copy(contentHash = "the-old-track-2", sizeBytes = 99),
                cloudTrack(2, of = 3),
            ),
        )
        val transport = AudiobookTransport(fixture.store, cloudRows = { fixture.audiobookRows() })
        val engine = fixture.engine(transport)

        engine.enqueueUpload(AB_SERVER, AB_BOOK, "audiobook", AB_ATTESTATION)
        advanceUntilIdle()

        assertEquals(listOf(trackPath(1)), transport.uploaded, "uploaded")
        assertEquals(
            sha256(trackBytes(1)).toHexString(),
            fixture.audiobookRows().single { it.relativePath == trackPath(1) }.contentHash,
        )
        assertEquals(
            LibraryAudiobookCloudState.InCloud(trackCount = 3, totalBytes = fixture.trackSizes.sum()),
            engine.observeLibraryAudiobook(AB_SERVER, AB_BOOK).first(),
        )
    }

    @Test
    fun aTrackWhoseExtensionChangedLeavesOneRowForItsNumber() = runTest {
        val fixture = AudiobookCloudFixture(this, trackCount = 4, cloudFiles = (0 until 4).map { cloudTrack(it, of = 4) })
        val m4a = trackName(3, "m4a")
        fixture.store.files.remove("$AB_FOLDER/${trackName(3)}")
        fixture.store.files["$AB_FOLDER/$m4a"] = trackBytes(3)
        fixture.tracks.tracks.value = fixture.tracks.tracks.value.map { track ->
            if (track.trackIndex == 3) track.copy(fileName = m4a) else track
        }
        val transport = AudiobookTransport(fixture.store)

        fixture.engine(transport).enqueueUpload(AB_SERVER, AB_BOOK, "audiobook", AB_ATTESTATION)
        advanceUntilIdle()

        assertEquals(
            listOf(trackPath(3, "m4a")),
            fixture.audiobookRows().map { it.relativePath }.filter { it.startsWith("audio/0004.") },
        )
        assertEquals(listOf(trackPath(3, "m4a")), transport.reserved)
    }

    @Test
    fun aDeleteThatFailsStopsTheBackupAndUploadsNothing() = runTest {
        val fixture = replacedTwelveWithTen(this)
        fixture.deletions.failAt += "file-${trackPath(0)}"
        val transport = AudiobookTransport(fixture.store)
        val engine = fixture.engine(transport)

        val result = runCatching { engine.enqueueUpload(AB_SERVER, AB_BOOK, "audiobook", AB_ATTESTATION) }
        advanceUntilIdle()

        assertTrue(result.isFailure, "the backup failed")
        assertEquals(emptyList(), transport.reserved, "reserved over stale rows")
        assertEquals(emptyList(), transport.uploaded, "uploaded over stale rows")
        assertEquals(12, fixture.audiobookRows().size)
    }

    @Test
    fun aReplaceBacksTheBookUpAgainWithItsStoredAttestation() = runTest {
        val fixture = replacedTwelveWithTen(this)
        (0 until 12).forEach { fixture.files.insertTransfer(completedUpload(it)) }
        val transport = AudiobookTransport(fixture.store)

        fixture.engine(transport).backUpReplacedAudiobook(AB_BOOK)
        advanceUntilIdle()

        assertEquals((0 until 10).map { trackPath(it) }, transport.reserved)
        assertEquals(List(10) { AB_ATTESTATION }, transport.attestations)
        assertEquals((0 until 10).map { trackPath(it) }, fixture.audiobookRows().map { it.relativePath }.sorted())
    }

    @Test
    fun theSameTracksAddedAgainStartNothing() = runTest {
        // Partly in Parrot Cloud and stopped: adding the same tracks again is not a replace.
        val fixture = AudiobookCloudFixture(this, trackCount = 3, cloudFiles = listOf(cloudTrack(0, of = 3)))
        fixture.files.insertTransfer(completedUpload(0))
        val transport = AudiobookTransport(fixture.store)

        fixture.engine(transport).backUpReplacedAudiobook(AB_BOOK)
        advanceUntilIdle()

        assertEquals(emptyList(), transport.reserved)
    }

    // -----------------------------------------------------------------------
    // H2: never whole with two rows of one number
    // -----------------------------------------------------------------------

    @Test
    fun twoAvailableRowsOfNumber4AreNotWholeAndNotRestored() = runTest {
        val m4a = cloudTrack(3, of = 4).copy(
            cloudBookFileId = "file-${trackPath(3, "m4a")}",
            relativePath = trackPath(3, "m4a"),
            fileName = "0004-of-0004.m4a",
        )
        val rows = (0 until 4).map { cloudTrack(it, of = 4) } + m4a
        val fixture = AudiobookCloudFixture(this, trackCount = 4, onDevice = false, cloudFiles = rows)
        val downloads = downloadsFor(4)
        val engine = fixture.engine(downloads = downloads)

        assertFalse(rows.holdsWholeAudiobook(4), "whole with two rows of number 4")
        runCatching { engine.enqueueDownload(AB_SERVER, AB_BOOK, "audiobook") }
        advanceUntilIdle()

        assertEquals(emptyList(), downloads.downloaded, "downloaded")
        assertNull(fixture.deviceFiles.getDeviceFile(AB_BOOK, "audiobook"))
        assertFalse(engine.observeLibraryAudiobook(AB_SERVER, AB_BOOK).first() is LibraryAudiobookCloudState.InCloud)
    }

    // -----------------------------------------------------------------------
    // H3: a book started again resumes after a restart
    // -----------------------------------------------------------------------

    @Test
    fun cancelAtTrack4StartAgainDieBetweenTwoTracksAndTheBookGoesOn() = runTest {
        val fixture = AudiobookCloudFixture(this, trackCount = 6)
        val first = fixture.engine(AudiobookTransport(fixture.store, hangUploadAt = setOf(trackPath(3))))
        first.enqueueUpload(AB_SERVER, AB_BOOK, "audiobook", AB_ATTESTATION)
        advanceUntilIdle()
        first.cancelTransfer(fixture.transfers().single { it.relativePath == trackPath(3) }.transferId)
        advanceUntilIdle()

        // The kept cancelled row is no error and nothing stuck on the sync status.
        assertEquals("cancelled", fixture.transfers().single { it.relativePath == trackPath(3) }.state)
        assertNull(first.observe().first(), "sync status with only a cancelled row")

        // The cancel came as the server finished track 4: the next sync brings its row back.
        fixture.files.upsertFileState(cloudTrack(3, of = 6))

        // Started again; the app dies between tracks 5 and 6 (track 6 is never queued).
        val app = Job()
        val track6 = fixture.store.files.remove("$AB_FOLDER/${trackName(5)}")!!
        fixture.engine(AudiobookTransport(fixture.store), job = app)
            .enqueueUpload(AB_SERVER, AB_BOOK, "audiobook", AB_ATTESTATION)
        advanceUntilIdle()
        app.cancel()
        runCurrent()
        fixture.store.files["$AB_FOLDER/${trackName(5)}"] = track6

        val transport = AudiobookTransport(fixture.store)
        val restarted = fixture.engine(transport)
        restarted.recoverPendingTransfers()
        advanceUntilIdle()

        assertEquals(listOf(trackPath(5)), transport.reserved, "reserved after the restart")
        assertEquals(
            LibraryAudiobookCloudState.InCloud(trackCount = 6, totalBytes = fixture.trackSizes.sum()),
            restarted.observeLibraryAudiobook(AB_SERVER, AB_BOOK).first(),
        )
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

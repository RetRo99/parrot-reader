package com.retro99.books.data.transfer

import com.retro99.books.data.CONTENT_HASH_ALGORITHM
import com.retro99.books.data.sha256
import com.retro99.books.data.toHexString
import com.retro99.books.domain.BookFileTransferRejectedException
import com.retro99.books.domain.LibraryAudiobookCloudState
import com.retro99.database.api.cloudfiles.CloudFileTransferEntity
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The fix round after two reviews (docs/library-audiobooks-backup-plan.md, items 10-13):
 * a removed or cancelled book stays stopped (C1), unsupported tracks are refused before the
 * first byte (C2), a second device knows the whole book (C3), progress and remove (C4).
 */
class LibraryAudiobookStopAndWholeTest {

    private fun downloadsFor(trackCount: Int, hangAt: Set<Int> = emptySet()) = AudiobookDownloads(
        bytesByFileId = (0 until trackCount).associate { "file-${trackPath(it)}" to trackBytes(it) },
        hangAt = hangAt.mapTo(mutableSetOf()) { "file-${trackPath(it)}" },
    )

    private fun secondDevice(scope: TestScope, trackCount: Int, vararg present: Int, of: Int? = trackCount) =
        AudiobookCloudFixture(
            scope,
            trackCount = trackCount,
            onDevice = false,
            cloudFiles = present.map { cloudTrack(it, of = of) },
        )

    // -----------------------------------------------------------------------
    // C1: a removed or cancelled book stays stopped
    // -----------------------------------------------------------------------

    @Test
    fun removeDuringAnUploadThenARestartSendsNothing() = runTest {
        val fixture = AudiobookCloudFixture(this, trackCount = 4)
        val app = Job()
        val engine = fixture.engine(AudiobookTransport(fixture.store, hangUploadAt = setOf(trackPath(1))), job = app)
        engine.enqueueUpload(AB_SERVER, AB_BOOK, "audiobook", AB_ATTESTATION)
        advanceUntilIdle()

        engine.deleteRemoteBackup(AB_SERVER, AB_BOOK, "audiobook")
        advanceUntilIdle()
        app.cancel()
        runCurrent()

        val transport = AudiobookTransport(fixture.store)
        fixture.engine(transport).recoverPendingTransfers()
        advanceUntilIdle()

        assertEquals(emptyList(), transport.reserved, "reserved after Remove and a restart")
        assertEquals(emptyList(), transport.uploaded, "uploaded after Remove and a restart")
    }

    @Test
    fun cancellingOneTrackThenARestartSendsNothing() = runTest {
        val fixture = AudiobookCloudFixture(this, trackCount = 4)
        val app = Job()
        val engine = fixture.engine(AudiobookTransport(fixture.store, hangUploadAt = setOf(trackPath(1))), job = app)
        engine.enqueueUpload(AB_SERVER, AB_BOOK, "audiobook", AB_ATTESTATION)
        advanceUntilIdle()
        val inFlight = fixture.transfers().single { it.relativePath == trackPath(1) }

        engine.cancelTransfer(inFlight.transferId)
        advanceUntilIdle()
        app.cancel()
        runCurrent()

        val transport = AudiobookTransport(fixture.store)
        fixture.engine(transport).recoverPendingTransfers()
        advanceUntilIdle()

        assertEquals(emptyList(), transport.reserved, "reserved after a cancel and a restart")
        assertEquals(emptyList(), transport.uploaded, "uploaded after a cancel and a restart")
    }

    @Test
    fun aCancelledBookGoesOnWhenTheUserStartsItAgain() = runTest {
        val fixture = AudiobookCloudFixture(this, trackCount = 3)
        val engine = fixture.engine(AudiobookTransport(fixture.store, hangUploadAt = setOf(trackPath(1))))
        engine.enqueueUpload(AB_SERVER, AB_BOOK, "audiobook", AB_ATTESTATION)
        advanceUntilIdle()
        engine.cancelTransfer(fixture.transfers().single { it.relativePath == trackPath(1) }.transferId)
        advanceUntilIdle()

        val transport = AudiobookTransport(fixture.store)
        val again = fixture.engine(transport)
        again.enqueueUpload(AB_SERVER, AB_BOOK, "audiobook", AB_ATTESTATION)
        advanceUntilIdle()

        assertEquals(listOf(trackPath(1), trackPath(2)), transport.reserved)
        assertEquals(
            LibraryAudiobookCloudState.InCloud(trackCount = 3, totalBytes = fixture.trackSizes.sum()),
            again.observeLibraryAudiobook(AB_SERVER, AB_BOOK).first(),
        )
    }

    @Test
    fun removeDuringADownloadThenARestartFetchesNothing() = runTest {
        val fixture = secondDevice(this, 3, 0, 1, 2)
        val app = Job()
        val engine = fixture.engine(downloads = downloadsFor(3, hangAt = setOf(1)), job = app)
        engine.enqueueDownload(AB_SERVER, AB_BOOK, "audiobook")
        advanceUntilIdle()

        engine.deleteRemoteBackup(AB_SERVER, AB_BOOK, "audiobook")
        advanceUntilIdle()
        app.cancel()
        runCurrent()

        val transport = AudiobookTransport(fixture.store)
        val downloads = downloadsFor(3)
        fixture.engine(transport, downloads = downloads).recoverPendingTransfers()
        advanceUntilIdle()

        assertEquals(emptyList(), downloads.downloaded, "downloaded after Remove and a restart")
        assertEquals(emptyList(), transport.reserved, "reserved after Remove and a restart")
    }

    @Test
    fun cancellingOneDownloadThenARestartFetchesNothing() = runTest {
        val fixture = secondDevice(this, 3, 0, 1, 2)
        val app = Job()
        val engine = fixture.engine(downloads = downloadsFor(3, hangAt = setOf(1)), job = app)
        engine.enqueueDownload(AB_SERVER, AB_BOOK, "audiobook")
        advanceUntilIdle()
        val inFlight = fixture.transfers().single { it.relativePath == trackPath(1) }

        engine.cancelTransfer(inFlight.transferId)
        advanceUntilIdle()
        app.cancel()
        runCurrent()

        val downloads = downloadsFor(3)
        fixture.engine(downloads = downloads).recoverPendingTransfers()
        advanceUntilIdle()

        assertEquals(emptyList(), downloads.downloaded, "downloaded after a cancel and a restart")
        assertNull(fixture.deviceFiles.getDeviceFile(AB_BOOK, "audiobook"))
    }

    // -----------------------------------------------------------------------
    // C2: unsupported tracks are refused before the first byte
    // -----------------------------------------------------------------------

    @Test
    fun aBookWithAnAacTrackReservesNothingAndIsRefused() = runTest {
        val fixture = AudiobookCloudFixture(this, trackCount = 3)
        val aac = "0002.aac"
        fixture.store.files.remove("$AB_FOLDER/${trackName(1)}")
        fixture.store.files["$AB_FOLDER/$aac"] = trackBytes(1)
        fixture.tracks.tracks.value = fixture.tracks.tracks.value.map { track ->
            if (track.trackIndex == 1) track.copy(fileName = aac) else track
        }
        val transport = AudiobookTransport(fixture.store)
        val engine = fixture.engine(transport)

        val refusal = assertFailsWith<BookFileTransferRejectedException> {
            engine.enqueueUpload(AB_SERVER, AB_BOOK, "audiobook", AB_ATTESTATION)
        }
        advanceUntilIdle()

        assertEquals("invalid_upload_metadata", refusal.reason)
        assertEquals(emptyList(), transport.reserved)
        assertTrue(fixture.transfers().isEmpty())
        assertEquals(0, fixture.usage.calls)
        assertEquals(LibraryAudiobookCloudState.NotInCloud, engine.observeLibraryAudiobook(AB_SERVER, AB_BOOK).first())
    }

    // -----------------------------------------------------------------------
    // C3: a second device knows the whole book
    // -----------------------------------------------------------------------

    @Test
    fun everyTrackGoesUpWithTheBooksTrackCountFromTheFirst() = runTest {
        val fixture = AudiobookCloudFixture(this, trackCount = 3)
        val transport = AudiobookTransport(fixture.store)

        fixture.engine(transport).enqueueUpload(AB_SERVER, AB_BOOK, "audiobook", AB_ATTESTATION)
        advanceUntilIdle()

        assertEquals((0 until 3).map { cloudTrackName(it, of = 3) }, transport.reservedFileNames)
        assertEquals(listOf(trackPath(0), trackPath(1), trackPath(2)), transport.reserved)
    }

    @Test
    fun aBookStoppedAtTrack3Of5DoesNotRestoreOnASecondDevice() = runTest {
        val fixture = secondDevice(this, 5, 0, 1)
        val downloads = downloadsFor(5)
        val engine = fixture.engine(downloads = downloads)

        runCatching { engine.enqueueDownload(AB_SERVER, AB_BOOK, "audiobook") }
        advanceUntilIdle()

        assertEquals(emptyList(), downloads.downloaded)
        assertNull(fixture.deviceFiles.getDeviceFile(AB_BOOK, "audiobook"))
        assertEquals(
            LibraryAudiobookCloudState.PartlyInCloud(tracksInCloud = 2, trackCount = 5),
            engine.observeLibraryAudiobook(AB_SERVER, AB_BOOK).first(),
        )
    }

    @Test
    fun aWholeBookOf5RestoresWithEachTrackIndexFromItsPath() = runTest {
        val fixture = secondDevice(this, 5, 4, 0, 2, 1, 3)
        val downloads = downloadsFor(5)

        fixture.engine(downloads = downloads).enqueueDownload(AB_SERVER, AB_BOOK, "audiobook")
        advanceUntilIdle()

        assertEquals(
            (0 until 5).map { it to trackName(it) },
            fixture.tracks.getTracks(AB_BOOK).map { it.trackIndex to it.fileName },
        )
    }

    @Test
    fun aBookWithTrack3MissingAnd4PresentIsNeverPacked() = runTest {
        val fixture = secondDevice(this, 5, 0, 1, 3, 4)
        val downloads = downloadsFor(5)
        val engine = fixture.engine(downloads = downloads)

        runCatching { engine.enqueueDownload(AB_SERVER, AB_BOOK, "audiobook") }
        advanceUntilIdle()

        assertEquals(emptyList(), downloads.downloaded)
        assertTrue(fixture.tracks.getTracks(AB_BOOK).isEmpty())
        assertEquals(
            LibraryAudiobookCloudState.PartlyInCloud(tracksInCloud = 4, trackCount = 5),
            engine.observeLibraryAudiobook(AB_SERVER, AB_BOOK).first(),
        )
    }

    @Test
    fun aDeviceHolding3Of5IsPartlyOnThisDevice() = runTest {
        val fixture = AudiobookCloudFixture(
            this,
            trackCount = 3,
            cloudFiles = (0 until 5).map { cloudTrack(it, of = 5) },
        )

        assertEquals(
            LibraryAudiobookCloudState.PartlyOnDevice(tracksOnDevice = 3, trackCount = 5),
            fixture.engine().observeLibraryAudiobook(AB_SERVER, AB_BOOK).first(),
        )
    }

    @Test
    fun aBookWithNoStoredCountIsNeverWhole() = runTest {
        val fixture = secondDevice(this, 3, 0, 1, 2, of = null)
        val downloads = downloadsFor(3)
        val engine = fixture.engine(downloads = downloads)

        val state = engine.observeLibraryAudiobook(AB_SERVER, AB_BOOK).first()
        runCatching { engine.enqueueDownload(AB_SERVER, AB_BOOK, "audiobook") }
        advanceUntilIdle()

        assertEquals(LibraryAudiobookCloudState.PartlyInCloud(tracksInCloud = 3, trackCount = 3), state)
        assertEquals(emptyList(), downloads.downloaded)
    }

    // -----------------------------------------------------------------------
    // C4: progress never says track 0; Remove goes on past a failed delete
    // -----------------------------------------------------------------------

    @Test
    fun uploadProgressTakesTheTrackFromItsPathNeverTrack0() = runTest {
        val fixture = AudiobookCloudFixture(this, trackCount = 3)
        fixture.files.insertTransfer(activeTransfer(index = 3, direction = "upload"))

        val state = fixture.engine().observeLibraryAudiobook(AB_SERVER, AB_BOOK).first()

        assertEquals(4, (state as LibraryAudiobookCloudState.Uploading).track)
    }

    @Test
    fun downloadProgressTakesTheTrackFromItsPathNeverTrack0() = runTest {
        val fixture = AudiobookCloudFixture(
            this,
            trackCount = 3,
            onDevice = false,
            cloudFiles = listOf(cloudTrack(0, of = 3), cloudTrack(1, status = "deleting", of = 3), cloudTrack(2, of = 3)),
        )
        fixture.files.insertTransfer(activeTransfer(index = 1, direction = "download"))

        val state = fixture.engine(downloads = downloadsFor(3)).observeLibraryAudiobook(AB_SERVER, AB_BOOK).first()

        assertEquals(2, (state as LibraryAudiobookCloudState.Downloading).track)
    }

    @Test
    fun removeWithOneFailingDeleteStillDeletesTheOthers() = runTest {
        val fixture = AudiobookCloudFixture(this, trackCount = 3, cloudFiles = (0 until 3).map { cloudTrack(it, of = 3) })
        fixture.deletions.failAt += "file-${trackPath(1)}"
        val engine = fixture.engine()

        val result = runCatching { engine.deleteRemoteBackup(AB_SERVER, AB_BOOK, "audiobook") }
        advanceUntilIdle()

        assertEquals(listOf("file-${trackPath(0)}", "file-${trackPath(2)}"), fixture.deletions.deleted)
        // What failed stays, so Remove again retries it; the caller hears that it failed.
        assertEquals(listOf(trackPath(1)), fixture.audiobookRows().map { it.relativePath })
        assertTrue(result.isFailure)
    }

    private fun activeTransfer(index: Int, direction: String) = CloudFileTransferEntity(
        transferId = "active-$direction-$index",
        serverId = AB_SERVER,
        direction = direction,
        libraryBookId = AB_BOOK,
        cloudBookFileId = "file-${trackPath(index)}",
        mediaType = "audiobook",
        stagingPath = null,
        sizeBytes = trackBytes(index).size.toLong(),
        bytesTransferred = 1,
        contentHash = sha256(trackBytes(index)).toHexString(),
        contentHashAlgorithm = CONTENT_HASH_ALGORITHM,
        uploadId = null,
        storagePath = null,
        tusUploadUrl = null,
        tusExpiresAt = null,
        rightsAttestation = if (direction == "upload") Json.encodeToString(AB_ATTESTATION) else null,
        relativePath = trackPath(index),
        sourcePath = "$AB_FOLDER/${trackName(index)}",
        state = "transferring",
        attemptCount = 0,
        nextAttemptAt = null,
        lastError = null,
        createdAt = "2026-10-18T00:00:00Z",
        updatedAt = "2026-10-18T00:00:00Z",
    )
}

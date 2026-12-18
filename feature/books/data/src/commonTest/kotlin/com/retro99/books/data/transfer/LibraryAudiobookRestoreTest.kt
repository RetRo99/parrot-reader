package com.retro99.books.data.transfer

import com.retro99.books.data.AUDIOBOOK_CONTENT_HASH_ALGORITHM
import com.retro99.books.data.CONTENT_HASH_ALGORITHM
import com.retro99.books.data.sha256
import com.retro99.books.data.toHexString
import com.retro99.books.domain.BookFileTransferRejectedException
import com.retro99.books.domain.LibraryAudiobookCloudState
import com.retro99.database.api.cloudfiles.CloudBookFileEntity
import com.retro99.database.api.cloudfiles.CloudFileTransferEntity
import com.retro99.database.api.library.DeviceFileEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A library audiobook in Parrot Cloud comes down onto another device, track by track. */
class LibraryAudiobookRestoreTest {

    private fun TestFixture(scope: kotlinx.coroutines.test.TestScope, trackCount: Int = 3, extra: List<CloudBookFileEntity> = emptyList()) =
        AudiobookCloudFixture(
            scope,
            trackCount = trackCount,
            onDevice = false,
            cloudFiles = (0 until trackCount).map { cloudTrack(it, of = trackCount) } + extra,
        )

    private fun downloads(trackCount: Int, refuseAt: Set<Int> = emptySet()) = AudiobookDownloads(
        bytesByFileId = (0 until trackCount).associate { "file-${trackPath(it)}" to trackBytes(it) } +
            ("epub-file" to "an epub".encodeToByteArray()),
        refuseAt = refuseAt.mapTo(mutableSetOf()) { "file-${trackPath(it)}" },
    )

    @Test
    fun everyTrackDownloadsIntoTheFolderInOrderThenTheRowsAreWritten() = runTest {
        val fixture = TestFixture(this)
        val transport = downloads(3)
        val engine = fixture.engine(downloads = transport)

        engine.enqueueDownload(AB_SERVER, AB_BOOK, "audiobook")
        advanceUntilIdle()

        assertEquals((0 until 3).map { "file-${trackPath(it)}" }, transport.downloaded)
        (0 until 3).forEach { index ->
            assertContentEquals(trackBytes(index), fixture.store.files["$AB_FOLDER/${trackName(index)}"])
        }
        val folder = fixture.deviceFiles.getDeviceFile(AB_BOOK, "audiobook")!!
        assertEquals(AB_FOLDER, folder.filePath)
        assertEquals(fixture.trackSizes.sum(), folder.fileSize)
        assertEquals(DeviceFileEntity.ORIGIN_CLOUD_DOWNLOAD, folder.origin)
        assertNull(folder.kind)
        assertEquals(AUDIOBOOK_CONTENT_HASH_ALGORITHM, folder.contentHashAlgorithm)
        // The same track-list hash an import of these tracks gives (LA1).
        val lines = (0 until 3).joinToString("\n") { index ->
            "${trackName(index)}\t${trackBytes(index).size}\t${sha256(trackBytes(index)).toHexString()}"
        }
        assertEquals(sha256(lines.encodeToByteArray()).toHexString(), folder.contentHash)
        val rows = fixture.tracks.getTracks(AB_BOOK)
        assertEquals((0 until 3).map { trackName(it) }, rows.map { it.fileName })
        assertEquals(fixture.trackSizes, rows.map { it.sizeBytes })
        assertEquals((0 until 3).map { sha256(trackBytes(it)).toHexString() }, rows.map { it.contentHash })
        assertEquals(
            LibraryAudiobookCloudState.InCloud(trackCount = 3, totalBytes = fixture.trackSizes.sum()),
            engine.observeLibraryAudiobook(AB_SERVER, AB_BOOK).first(),
        )
    }

    @Test
    fun trackLengthsAreMeasuredAfterTheDownload() = runTest {
        val fixture = TestFixture(this)

        fixture.engine(downloads = downloads(3)).enqueueDownload(AB_SERVER, AB_BOOK, "audiobook")
        advanceUntilIdle()

        assertEquals((0 until 3).map { "$AB_FOLDER/${trackName(it)}" }, fixture.measurer.measured)
        assertEquals(List(3) { 60_000L }, fixture.tracks.getTracks(AB_BOOK).map { it.durationMs })
    }

    @Test
    fun aFailureAtTrackKKeepsTheTracksBeforeItAndSaysSo() = runTest {
        val fixture = TestFixture(this, trackCount = 4)
        val transport = downloads(4, refuseAt = setOf(2))
        val engine = fixture.engine(downloads = transport)

        engine.enqueueDownload(AB_SERVER, AB_BOOK, "audiobook")
        advanceUntilIdle()

        assertEquals(listOf("file-${trackPath(0)}", "file-${trackPath(1)}"), transport.downloaded)
        assertContentEquals(trackBytes(0), fixture.store.files["$AB_FOLDER/${trackName(0)}"])
        assertContentEquals(trackBytes(1), fixture.store.files["$AB_FOLDER/${trackName(1)}"])
        assertFalse("$AB_FOLDER/${trackName(3)}" in fixture.store.files)
        // Not a playable book yet: no device file and no track rows until every track is here.
        assertNull(fixture.deviceFiles.getDeviceFile(AB_BOOK, "audiobook"))
        assertTrue(fixture.tracks.getTracks(AB_BOOK).isEmpty())
        assertEquals(
            LibraryAudiobookCloudState.PartlyOnDevice(tracksOnDevice = 2, trackCount = 4),
            engine.observeLibraryAudiobook(AB_SERVER, AB_BOOK).first(),
        )
    }

    @Test
    fun downloadingAgainFetchesOnlyTheMissingTracks() = runTest {
        val fixture = TestFixture(this, trackCount = 3)
        fixture.engine(downloads = downloads(3, refuseAt = setOf(1))).enqueueDownload(AB_SERVER, AB_BOOK, "audiobook")
        advanceUntilIdle()

        val transport = downloads(3)
        fixture.engine(downloads = transport).enqueueDownload(AB_SERVER, AB_BOOK, "audiobook")
        advanceUntilIdle()

        assertEquals(listOf("file-${trackPath(1)}", "file-${trackPath(2)}"), transport.downloaded)
        assertEquals(3, fixture.tracks.getTracks(AB_BOOK).size)
    }

    @Test
    fun aRestartBetweenTwoTracksGoesOnWithTheRestore() = runTest {
        val fixture = TestFixture(this, trackCount = 3)
        fixture.store.files["$AB_FOLDER/${trackName(0)}"] = trackBytes(0)
        fixture.files.insertTransfer(completedDownload(0))

        val transport = downloads(3)
        fixture.engine(downloads = transport).recoverPendingTransfers()
        advanceUntilIdle()

        assertEquals(listOf("file-${trackPath(1)}", "file-${trackPath(2)}"), transport.downloaded)
        assertEquals(AB_FOLDER, fixture.deviceFiles.getDeviceFile(AB_BOOK, "audiobook")?.filePath)
    }

    @Test
    fun anEpubRestoreIsUnchanged() = runTest {
        val epub = CloudBookFileEntity(
            libraryBookId = AB_BOOK,
            cloudBookFileId = "epub-file",
            mediaType = "ebook",
            relativePath = "",
            fileName = "book.epub",
            status = "available",
            sizeBytes = "an epub".length.toLong(),
            contentHash = sha256("an epub".encodeToByteArray()).toHexString(),
            contentHashAlgorithm = CONTENT_HASH_ALGORITHM,
            remoteRevision = 1,
            updatedAt = "before",
        )
        val fixture = TestFixture(this, extra = listOf(epub))
        val transport = downloads(3)

        fixture.engine(downloads = transport).enqueueDownload(AB_SERVER, AB_BOOK, "ebook")
        advanceUntilIdle()

        assertEquals(listOf("epub-file"), transport.downloaded)
        val transfer = fixture.transfers().single()
        assertEquals("", transfer.relativePath)
        assertEquals("completed", transfer.state)
        assertNull(fixture.deviceFiles.getDeviceFile(AB_BOOK, "audiobook"))
    }

    @Test
    fun aDeviceThatKeepsNoAudiobooksRefusesToFetchOne() = runTest {
        val fixture = TestFixture(this)
        fixture.store.keepsAudiobooks = false
        val transport = downloads(3)
        val engine = fixture.engine(downloads = transport)

        assertFalse(engine.supportsAudiobookFiles())
        assertFailsWith<BookFileTransferRejectedException> {
            engine.enqueueDownload(AB_SERVER, AB_BOOK, "audiobook")
        }
        advanceUntilIdle()
        assertTrue(transport.downloaded.isEmpty())
    }

    private fun completedDownload(index: Int) = CloudFileTransferEntity(
        transferId = "down-$index",
        serverId = AB_SERVER,
        direction = "download",
        libraryBookId = AB_BOOK,
        cloudBookFileId = "file-${trackPath(index)}",
        mediaType = "audiobook",
        stagingPath = null,
        sizeBytes = trackBytes(index).size.toLong(),
        bytesTransferred = trackBytes(index).size.toLong(),
        contentHash = sha256(trackBytes(index)).toHexString(),
        contentHashAlgorithm = CONTENT_HASH_ALGORITHM,
        uploadId = null,
        storagePath = null,
        tusUploadUrl = null,
        tusExpiresAt = null,
        rightsAttestation = null,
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

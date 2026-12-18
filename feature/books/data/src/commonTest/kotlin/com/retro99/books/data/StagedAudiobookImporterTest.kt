package com.retro99.books.data

import com.github.michaelbull.result.get
import com.github.michaelbull.result.getError
import com.retro99.base.book.BookFingerprintId
import com.retro99.base.result.AppError
import com.retro99.books.data.audio.isNoSpaceLeft
import com.retro99.books.data.source.LibraryLocalDataSource
import com.retro99.books.data.transfer.BookFileTransferFileStore
import com.retro99.books.domain.BackupAllResult
import com.retro99.books.domain.BookFileTransfer
import com.retro99.books.domain.BookFileTransferManager
import com.retro99.books.domain.StagedTrackFingerprint
import com.retro99.books.domain.UploadRightsAttestation
import com.retro99.database.api.library.DeviceFileEntity
import com.retro99.database.api.library.LibraryAudioTrackEntity
import com.retro99.database.api.library.LibraryAudioTracksDatabase
import com.retro99.database.api.library.LibraryBookEntity
import com.retro99.database.api.sync.SyncOutboxEntry
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A library audiobook (docs/library-audiobooks-plan.md §2-3): a folder `<id>_audiobook/` of
 * tracks `0001.<ext>`... in play order, one `device_files` row and one track row per file, moved
 * in under the import journal. A process death is an [Error] none of the import's cleanup
 * catches; "the next start" is a new data source over the same disk and database.
 */
class StagedAudiobookImporterTest {

    private val deviceFiles = FakeDeviceFilesDatabase()
    private val books = FakeLibraryBooksDatabase(deviceFiles = deviceFiles)
    private val tracksStore = InMemoryAudioTracks(books, deviceFiles)
    private val tracks = DyingTracks(tracksStore)
    private val disk = InMemoryFileStore()
    private val fileStore = DyingFileStore(disk)
    private val journal = FakeLibraryImportJournal()
    private val measurer = FakeMeasurer()
    private val transfers = ReplacedRecorder()

    private fun newProcess() = LibraryLocalDataSource(
        libraryBooksDatabase = books,
        deviceFilesDatabase = deviceFiles,
        cloudFilesDatabase = InMemoryCloudFilesDatabase(),
        databaseExecutor = DirectDatabaseExecutor,
        fileStore = fileStore,
        importJournal = journal,
        audioTracksDatabase = tracks,
        bookIdOwner = TestBookIdOwner,
    )

    private fun importer(source: LibraryLocalDataSource = newProcess()) = StagedAudiobookImporter(
        libraryLocalSource = source,
        fileStore = fileStore,
        durations = LibraryAudiobookDurations(tracksStore, deviceFiles, measurer),
        transferManager = transfers,
    )

    private val metadata = AudiobookMetadata(title = "The Story of Pocahontas", author = "Charles Dudley Warner")

    @Test
    fun `tracks keep the given play order numbered from 0001 with their extensions`() = runTest {
        // Given 10 tracks: by name, track10 sorts before track2; by number it is last
        val staged = (1..10).map { number -> stage("track$number", if (number == 3) "m4a" else "mp3") }

        // When
        val added = assertNotNull(importer().importStagedTracks(staged, metadata).get())

        // Then
        val folder = "/library/${added.libraryBookId}_audiobook"
        val names = tracksStore.getTracks(added.libraryBookId).map { it.fileName }
        assertEquals((1..10).map { number -> number.toString().padStart(4, '0') + if (number == 3) ".m4a" else ".mp3" }, names)
        assertEquals("track10", disk.files.getValue("$folder/0010.mp3").decodeToString())
        assertEquals("track2", disk.files.getValue("$folder/0002.mp3").decodeToString())
        assertEquals("track3", disk.files.getValue("$folder/0003.m4a").decodeToString())
        val file = assertNotNull(deviceFiles.files.value.single())
        assertEquals("audiobook", file.mediaType)
        assertEquals(folder, file.filePath)
        assertEquals((1..10).sumOf { "track$it".length.toLong() }, file.fileSize)
        assertNull(file.kind)
        assertTrue(staged.none { track -> track.stagedPath in disk.files }, "staged copies are used up")
        assertTrue(journal.entries.isEmpty())
        assertEquals("The Story of Pocahontas", books.books.value.getValue(added.libraryBookId).title)
        assertEquals(1, books.outbox.size, "the book's details sync like an EPUB's")
        assertTrue("\"revive\":true" in books.outbox.single().payload)
    }

    @Test
    fun `every import is a new id from its tracks and never the source's`() = runTest {
        // When
        val first = assertNotNull(importer().importStagedTracks(listOf(stage("a")), metadata.copy(sourceBookId = "abs-item-1")).get())
        val second = assertNotNull(importer().importStagedTracks(listOf(stage("b")), metadata.copy(sourceBookId = "abs-item-1")).get())

        // Then
        assertNotEquals("abs-item-1", first.libraryBookId)
        assertNotEquals(first.libraryBookId, second.libraryBookId)
        assertTrue(first.isNewBook && second.isNewBook)
    }

    @Test
    fun `the same tracks again find the book already here`() = runTest {
        // Given
        val first = assertNotNull(importer().importStagedTracks(listOf(stage("one"), stage("two")), metadata).get())

        // When
        val again = assertNotNull(importer().importStagedTracks(listOf(stage("one"), stage("two")), metadata).get())

        // Then
        assertEquals(first.libraryBookId, again.libraryBookId)
        assertEquals(false, again.isNewBook)
        assertEquals(1, books.books.value.size)
        assertEquals(2, tracksStore.tracks.value.size)
        val hash = deviceFiles.files.value.single().contentHash!!
        assertEquals(first.libraryBookId, newProcess().findBookWithDeviceFile(AUDIOBOOK_CONTENT_HASH_ALGORITHM, hash))
    }

    @Test
    fun `adding an audiobook to an EPUB book keeps the EPUB`() = runTest {
        // Given
        books.upsertLibraryBook(testLibraryBook("epub-book"))
        val epub = testDeviceFile("epub-book")
        deviceFiles.upsertDeviceFile(epub)
        disk.files[epub.filePath] = byteArrayOf(1)

        // When
        val added = assertNotNull(
            importer().importStagedTracks(listOf(stage("x")), metadata, addToLibraryBookId = "epub-book").get(),
        )

        // Then
        assertEquals("epub-book" to false, added.libraryBookId to added.isNewBook)
        assertEquals(setOf("ebook", "audiobook"), deviceFiles.files.value.map { it.mediaType }.toSet())
        assertTrue(epub.filePath in disk.files)
        assertTrue("/library/epub-book_audiobook/0001.mp3" in disk.files)
        assertEquals(1, books.books.value.size)
    }

    @Test
    fun `the catalogue's staged tracks become one book in order with their own extensions`() = runTest {
        // Given
        val staged = listOf(stage("one", "mp3"), stage("two", "m4a"), stage("three", "mp3"))

        // When
        val id = assertNotNull(
            StagedAudiobookImportManagerImpl(importer()).importStagedAudiobookTracks(staged.map { it.stagedPath }, "Saga").get()?.libraryBookId,
        )

        // Then
        assertEquals(listOf("0001.mp3", "0002.m4a", "0003.mp3"), tracksStore.getTracks(id).map { it.fileName })
        assertEquals("Saga", books.books.value.getValue(id).title)
        assertEquals(DeviceFileEntity.ORIGIN_CATALOGUE_DOWNLOAD, deviceFiles.files.value.single().origin)
        assertTrue(staged.none { it.stagedPath in disk.files })
    }

    @Test
    fun `the catalogue's staged tracks import by rename when the disk has less free than the book is`() = runTest {
        // Given
        disk.freeSpace = 1
        val staged = listOf(stage("one", "mp3"), stage("two", "m4a"))

        // When
        val id = assertNotNull(StagedAudiobookImportManagerImpl(importer()).importStagedAudiobookTracks(staged.map { it.stagedPath }, "Saga").get()?.libraryBookId)

        // Then
        assertEquals(2, tracksStore.getTracks(id).size)
        assertTrue(staged.none { it.stagedPath in disk.files })
    }

    @Test
    fun `a staged single file imports by rename when the disk has less free than the book is`() = runTest {
        // Given
        disk.freeSpace = 1
        val staged = listOf(stage("123456"))

        // When
        val added = assertNotNull(importer().importStagedTracks(staged, metadata).get())

        // Then
        assertEquals(1, tracksStore.getTracks(added.libraryBookId).size)
        assertTrue(staged.none { it.stagedPath in disk.files })
    }

    @Test
    fun `a move that has to copy fails with the storage error and keeps every staged track`() = runTest {
        // Given
        disk.movesByRename = false
        disk.freeSpace = 4
        val staged = listOf(stage("one", "mp3"), stage("two", "m4a"), stage("three", "mp3"))

        // When
        val error = importer().importStagedTracks(staged, metadata).getError()

        // Then
        val notEnough = assertIs<NotEnoughSpaceToMove>(assertIs<AppError.UnknownError>(error).throwable)
        assertEquals(4L, notEnough.freeBytes)
        assertEquals(staged.map { it.stagedPath }.toSet(), disk.files.keys, "the staged tracks stay and no half book is in the library")
        assertTrue(books.books.value.isEmpty())
        assertTrue(deviceFiles.files.value.isEmpty())
        assertTrue(journal.entries.isEmpty())
    }

    @Test
    fun `a track that cannot go back to staging stays in the library folder instead of being deleted`() = runTest {
        // Given: track two fails to land, and the copy that would put track one back hits the space check.
        val staged = listOf(stage("one", "mp3"), stage("two", "mp3"))
        val bytesOfOne = disk.files.getValue(staged[0].stagedPath).toList()
        disk.failMove = { from, to ->
            when {
                from == staged[1].stagedPath -> IllegalStateException("disk error")
                to == staged[0].stagedPath -> NotEnoughSpaceToMove(3, 0)
                else -> null
            }
        }

        // When
        importer().importStagedTracks(staged, metadata)

        // Then
        assertTrue(disk.files.values.any { it.toList() == bytesOfOne }, "the first track's bytes still exist")
    }

    @Test
    fun `a folder kept because a track could not go back is swept by the next settle for QA-BUG-2214`() = runTest {
        // Given: the failed attach of the test above left the folder in the library, with no row naming it
        val staged = listOf(stage("one", "mp3"), stage("two", "mp3"))
        disk.failMove = { from, to ->
            when {
                from == staged[1].stagedPath -> IllegalStateException("disk error")
                to == staged[0].stagedPath -> NotEnoughSpaceToMove(3, 0)
                else -> null
            }
        }
        importer().importStagedTracks(staged, metadata)
        assertEquals(1, journal.entries.size, "the entry stays so the folder is not forgotten")
        disk.failMove = { _, _ -> null }

        // When
        newProcess().reconcileInterruptedImports()

        // Then
        assertTrue(journal.entries.isEmpty())
        assertEquals(setOf(staged[1].stagedPath), disk.files.keys, "only the track that never moved is left")
    }

    @Test
    fun `the space error names no audiobook and reads as no space left`() {
        val error = NotEnoughSpaceToMove(10, 4)
        assertTrue("audiobook" !in error.message.orEmpty().lowercase())
        assertTrue(error.isNoSpaceLeft())
    }

    @Test
    fun `a single file that has to copy fails with the storage error and is kept staged`() = runTest {
        // Given
        disk.movesByRename = false
        disk.freeSpace = 5
        val staged = listOf(stage("123456"))

        // When
        val error = importer().importStagedTracks(staged, metadata).getError()

        // Then
        assertIs<NotEnoughSpaceToMove>(assertIs<AppError.UnknownError>(error).throwable)
        assertEquals(setOf(staged.single().stagedPath), disk.files.keys)
        assertTrue(books.books.value.isEmpty())
    }

    @Test
    fun `a move that has to copy imports when each track fits`() = runTest {
        // Given
        disk.movesByRename = false
        disk.freeSpace = 10
        val staged = listOf(stage("one", "mp3"), stage("two", "m4a"))

        // When
        val added = assertNotNull(importer().importStagedTracks(staged, metadata).get())

        // Then
        assertEquals(2, tracksStore.getTracks(added.libraryBookId).size)
        assertTrue(staged.none { it.stagedPath in disk.files })
    }

    @Test
    fun `the hash the catalogue records for staged tracks is the one the library keeps and finds the book by`() = runTest {
        // Given
        val staged = listOf(stage("one", "mp3"), stage("two", "m4a"), stage("three", "mp3"))
        val manager = StagedAudiobookImportManagerImpl(importer())
        val fingerprints = staged.map { StagedTrackFingerprint(it.extension, fileStore.size(it.stagedPath), fileStore.contentHash(it.stagedPath)) }

        // When
        val id = assertNotNull(manager.importStagedAudiobookTracks(staged.map { it.stagedPath }, "Saga").get()?.libraryBookId)

        // Then
        assertEquals(deviceFiles.files.value.single().contentHash, manager.contentHashOf(fingerprints))
        assertEquals(id, manager.findAudiobookOnDevice(manager.contentHashOf(fingerprints)))
        assertNull(manager.findAudiobookOnDevice("not a hash"))
    }

    @Test
    fun `dying before the first track moves leaves the staged tracks and nothing in the library`() = runTest {
        dieAndSettle { fileStore.dieBeforeMove = 1 }

        assertEquals(setOf("/staging/t1.mp3", "/staging/t2.mp3", "/staging/t3.mp3"), disk.files.keys)
        assertLibraryEmpty()
    }

    @Test
    fun `dying after some tracks moved deletes the folder`() = runTest {
        dieAndSettle { fileStore.dieAfterMove = 2 }

        assertEquals(setOf("/staging/t3.mp3"), disk.files.keys)
        assertLibraryEmpty()
    }

    @Test
    fun `dying after every track moved deletes the folder`() = runTest {
        dieAndSettle { fileStore.dieAfterMove = 3 }

        assertTrue(disk.files.isEmpty())
        assertLibraryEmpty()
    }

    @Test
    fun `dying after the rows were written keeps the audiobook`() = runTest {
        dieAndSettle { tracks.dieAfterInsert = true }

        val book = books.books.value.values.single()
        assertEquals(3, tracksStore.getTracks(book.libraryBookId).size)
        assertEquals(3, disk.files.keys.count { it.startsWith("/library/${book.libraryBookId}_audiobook/") })
        assertTrue(journal.entries.isEmpty())
    }

    @Test
    fun `a failed move puts the moved tracks back in staging`() = runTest {
        // Given
        fileStore.failOnMove = 2
        val staged = listOf(stage("t1"), stage("t2"))

        // When
        val error = importer().importStagedTracks(staged, metadata).getError()

        // Then
        assertNotNull(error)
        assertEquals(setOf("/staging/t1.mp3", "/staging/t2.mp3"), disk.files.keys)
        assertLibraryEmpty()
    }

    @Test
    fun `unmeasured tracks are measured after the import and stored`() = runTest {
        // Given: the second track cannot be measured
        measurer.lengths["0001.mp3"] = 61_000L
        measurer.lengths["0003.mp3"] = 5_000L

        // When
        val added = assertNotNull(importer().importStagedTracks(listOf(stage("a"), stage("b"), stage("c")), metadata).get())

        // Then
        assertEquals(listOf(61_000L, null, 5_000L), tracksStore.getTracks(added.libraryBookId).map { it.durationMs })
        assertEquals(3, measurer.measured.size)

        // When measured again, only the missing one is asked for
        measurer.measured.clear()
        LibraryAudiobookDurations(tracksStore, deviceFiles, measurer).measureMissing(added.libraryBookId)
        assertEquals(listOf("/library/${added.libraryBookId}_audiobook/0002.mp3"), measurer.measured)
    }

    @Test
    fun `the book lists its track lengths only once every track is measured`() = runTest {
        // Given: the second track cannot be measured yet
        measurer.lengths["0001.mp3"] = 61_000L
        val added = assertNotNull(importer().importStagedTracks(listOf(stage("a"), stage("b")), metadata).get())
        assertNull(newProcess().getLibraryBook(added.libraryBookId)?.audioTrackDurationsMs)

        // When
        measurer.lengths["0002.mp3"] = 5_000L
        LibraryAudiobookDurations(tracksStore, deviceFiles, measurer).measureMissing(added.libraryBookId)

        // Then
        assertEquals(listOf(61_000L, 5_000L), newProcess().getLibraryBook(added.libraryBookId)?.audioTrackDurationsMs)
        assertEquals(listOf(61_000L, 5_000L), newProcess().observeLibrary().first().single().audioTrackDurationsMs)
    }

    @Test
    fun `deleting the book from the device deletes its folder`() = runTest {
        // Given
        val added = assertNotNull(importer().importStagedTracks(listOf(stage("a"), stage("b")), metadata).get())

        // When
        newProcess().deleteBookFromDevice(added.libraryBookId)

        // Then
        assertTrue(disk.files.keys.none { it.startsWith("/library/") })
        assertEquals(listOf(added.libraryBookId), books.deletedFromDevice)
    }

    @Test
    fun `a replaced audiobook is backed up again and a new one is not`() = runTest {
        // Given a book whose folder went missing
        val added = assertNotNull(importer().importStagedTracks(listOf(stage("one"), stage("two")), metadata).get())
        disk.files.keys.removeAll { it.startsWith("/library/") }

        // When its tracks are imported again, now three
        importer().importStagedTracks(listOf(stage("1"), stage("2"), stage("3")), metadata, addToLibraryBookId = added.libraryBookId)

        // Then only the replace asks for a backup
        assertEquals(listOf(added.libraryBookId), transfers.replaced)
    }

    private suspend fun dieAndSettle(arm: () -> Unit) {
        arm()
        assertFailsWith<ProcessDied> {
            importer().importStagedTracks(listOf(stage("t1"), stage("t2"), stage("t3")), metadata)
        }
        fileStore.dieBeforeMove = 0
        fileStore.dieAfterMove = 0
        tracks.dieAfterInsert = false
        newProcess().reconcileInterruptedImports()
        assertTrue(journal.entries.isEmpty())
    }

    @Test
    fun `an audiobook id comes from its track list hash under its own tag`() = runTest {
        // When
        val added = assertNotNull(importer().importStagedTracks(listOf(stage("one"), stage("two")), metadata).get())

        // Then: the tag tells a track list from a file's bytes, and the id is the one the fingerprint names
        val book = books.books.value.getValue(added.libraryBookId)
        assertEquals("tracks-sha-256-v1", book.sourceContentHashAlgorithm)
        assertEquals("tracks-sha-256-v1", deviceFiles.files.value.single().contentHashAlgorithm)
        assertEquals(
            BookFingerprintId.bookIdFor(TestBookIdOwner.namespace(), "tracks-sha-256-v1", assertNotNull(book.sourceContentHash)),
            added.libraryBookId,
        )
    }

    @Test
    fun `an audiobook already on the shelf under the old file tag is found again and not copied`() = runTest {
        // Given a book that an earlier build tagged like a file's bytes
        val first = assertNotNull(importer().importStagedTracks(listOf(stage("a"), stage("b")), metadata).get())
        deviceFiles.files.value = deviceFiles.files.value.map { file -> file.copy(contentHashAlgorithm = CONTENT_HASH_ALGORITHM) }
        books.books.value = books.books.value.mapValues { (_, book) -> book.copy(sourceContentHashAlgorithm = CONTENT_HASH_ALGORITHM) }

        // When the same tracks are imported again
        val second = assertNotNull(importer().importStagedTracks(listOf(stage("a"), stage("b")), metadata).get())

        // Then it is the same book
        assertFalse(second.isNewBook)
        assertEquals(first.libraryBookId, second.libraryBookId)
        assertEquals(1, books.books.value.size)
    }

    private fun assertLibraryEmpty() {
        assertTrue(books.books.value.isEmpty())
        assertTrue(deviceFiles.files.value.isEmpty())
        assertTrue(tracksStore.tracks.value.isEmpty())
        assertTrue(disk.files.keys.none { it.startsWith("/library/") })
    }

    private fun stage(name: String, extension: String = "mp3"): StagedAudioTrack {
        val path = "/staging/$name.$extension"
        disk.files[path] = name.encodeToByteArray()
        return StagedAudioTrack(stagedPath = path, extension = extension)
    }

    private class ProcessDied : Error("The process died here")

    /** Records only what a replace asks of the transfers; nothing else may be called. */
    internal class ReplacedRecorder : BookFileTransferManager {
        val replaced = mutableListOf<String>()
        override suspend fun backUpReplacedAudiobook(libraryBookId: String) {
            replaced += libraryBookId
        }
        override fun supportsUpload(serverId: String) = error("unused")
        override fun supportsDownload(serverId: String) = error("unused")
        override fun supportsDeletion(serverId: String) = error("unused")
        override suspend fun enqueueUpload(
            serverId: String,
            libraryBookId: String,
            mediaType: String,
            rightsAttestation: UploadRightsAttestation,
        ): String = error("unused")
        override suspend fun backupAll(serverId: String, rightsAttestation: UploadRightsAttestation): BackupAllResult = error("unused")
        override suspend fun enqueueDownload(serverId: String, libraryBookId: String, mediaType: String): String = error("unused")
        override suspend fun removeDownload(serverId: String, libraryBookId: String, mediaType: String) = error("unused")
        override suspend fun deleteRemoteBackup(serverId: String, libraryBookId: String, mediaType: String) = error("unused")
        override suspend fun invalidateCloudFile(cloudBookFileId: String) = error("unused")
        override suspend fun cancel(serverId: String, libraryBookId: String) = error("unused")
        override suspend fun cancelTransfer(transferId: String) = error("unused")
        override suspend fun retry(transferId: String) = error("unused")
        override fun observeForBook(serverId: String, libraryBookId: String): Flow<List<BookFileTransfer>> = error("unused")
    }

    /** Counts moves from 1; 0 is off. */
    private class DyingFileStore(private val delegate: InMemoryFileStore) : BookFileTransferFileStore by delegate {
        var dieBeforeMove = 0
        var dieAfterMove = 0
        var failOnMove = 0
        private var moves = 0

        override fun contentHash(path: String): String = delegate.contentHash(path)

        override fun libraryFolderPath(libraryBookId: String, mediaType: String) =
            delegate.libraryFolderPath(libraryBookId, mediaType)

        override suspend fun freeSpaceBytes() = delegate.freeSpaceBytes()

        override suspend fun moveToImportedStore(stagingPath: String, destinationPath: String) {
            // Only moves out of staging count; moving a track back is never one of them.
            val counted = stagingPath.startsWith("/staging/")
            if (counted) moves++
            if (counted && moves == dieBeforeMove) throw ProcessDied()
            if (counted && moves == failOnMove) error("Injected move failure")
            delegate.moveToImportedStore(stagingPath, destinationPath)
            if (counted && moves == dieAfterMove) throw ProcessDied()
        }
    }

    private class DyingTracks(private val delegate: LibraryAudioTracksDatabase) : LibraryAudioTracksDatabase by delegate {
        var dieAfterInsert = false

        override suspend fun insertImportedAudiobook(
            book: LibraryBookEntity,
            file: DeviceFileEntity,
            tracks: List<LibraryAudioTrackEntity>,
            outboxEntry: SyncOutboxEntry,
        ) {
            delegate.insertImportedAudiobook(book, file, tracks, outboxEntry)
            if (dieAfterInsert) throw ProcessDied()
        }
    }

    /** Lengths by file name; a name not listed cannot be measured. */
    internal class FakeMeasurer : AudioTrackDurationMeasurer {
        val lengths = mutableMapOf<String, Long>()
        val measured = mutableListOf<String>()

        override suspend fun measureMs(path: String): Long? {
            measured += path
            return lengths[path.substringAfterLast('/')]
        }
    }
}

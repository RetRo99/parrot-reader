package com.retro99.books.data.source

import com.github.michaelbull.result.onSuccess
import com.retro99.base.book.BookFingerprintId
import com.retro99.base.result.AppResult
import com.retro99.base.result.CompletableResult
import com.retro99.books.data.audioTrackFileName
import com.retro99.books.data.model.LibraryBookJsonCodec
import com.retro99.books.data.model.LibraryBookMetadataJson
import com.retro99.books.data.transfer.BookFileTransferFileStore
import com.retro99.books.domain.DeviceLibraryRepository
import com.retro99.books.domain.model.BookType
import com.retro99.database.api.DatabaseExecutor
import com.retro99.database.api.cloudfiles.CloudBookFileEntity
import com.retro99.database.api.cloudfiles.CloudFilesDatabase
import com.retro99.books.data.AUDIOBOOK_CONTENT_HASH_ALGORITHM
import com.retro99.books.data.CONTENT_HASH_ALGORITHM
import com.retro99.database.api.library.DeviceFileEntity
import com.retro99.database.api.library.LibraryAudioTrackEntity
import com.retro99.database.api.library.LibraryAudioTracksDatabase
import com.retro99.database.api.library.durationsMsWhenAllMeasured
import com.retro99.database.api.library.DeviceFilesDatabase
import com.retro99.database.api.library.LibraryBookEntity
import com.retro99.database.api.library.LibraryBooksDatabase
import com.retro99.database.api.library.LibraryImportJournalDatabase
import com.retro99.database.api.library.LibraryImportJournalEntry
import com.retro99.database.api.sync.SyncOutboxEntry
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single
import kotlin.time.Clock
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

@OptIn(ExperimentalUuidApi::class)
@Single(binds = [LibraryLocalSource::class, DeviceLibraryRepository::class])
internal class LibraryLocalDataSource(
    @Provided private val libraryBooksDatabase: LibraryBooksDatabase,
    @Provided private val deviceFilesDatabase: DeviceFilesDatabase,
    @Provided private val cloudFilesDatabase: CloudFilesDatabase,
    @Provided private val databaseExecutor: DatabaseExecutor,
    @Provided private val fileStore: BookFileTransferFileStore,
    @Provided private val importJournal: LibraryImportJournalDatabase,
    @Provided private val audioTracksDatabase: LibraryAudioTracksDatabase,
    @Provided private val bookIdOwner: BookIdOwner,
) : LibraryLocalSource, DeviceLibraryRepository {

    // One import at a time: the duplicate lookup and the write that follows must not
    // interleave with another import of the same bytes, nor with an identity rename
    // (the reconciler holds the same lock, QA-BUG-0556).
    private val importMutex get() = LibraryImportLock.mutex

    override suspend fun addStagedFile(file: ImportedFileCandidate): AppResult<AddedLibraryFile> {
        return importMutex.withLock {
            // Once the file starts moving, finish: a cancellation that lands after the rows
            // are committed must not undo the move and leave them pointing at nothing.
            withContext(NonCancellable) {
                databaseExecutor.executeDatabaseOperation {
                    // Whatever an earlier process left half-done could be mistaken for this
                    // import's own files, so it is settled first.
                    settleJournal()
                    val matchId = findBookWithContent(file.contentHashAlgorithm, file.sourceContentHash)
                    if (matchId != null) {
                        val bookId = attachToExistingBook(matchId, file)
                        AddedLibraryFile(bookId, isNewBook = reviveDeletedBook(bookId, file.mediaType, file.kind.value))
                    } else {
                        AddedLibraryFile(createBook(file), isNewBook = true)
                    }
                }.onSuccess {
                    // The staged copy is used up: moved into the library, or a duplicate.
                    // After a failure it stays (or is put back) so the import can be retried.
                    deleteQuietly(file.stagedPath)
                }
            }
        }
    }

    override suspend fun addStagedAudiobook(audiobook: ImportedAudiobookCandidate): AppResult<AddedLibraryFile> {
        // The same lock and journal as a single file: settleJournal deletes the folder of any
        // import still unfinished, so none may be running beside it.
        return importMutex.withLock {
            withContext(NonCancellable) {
                databaseExecutor.executeDatabaseOperation {
                    settleJournal()
                    val existingId = audiobook.addToLibraryBookId
                        ?: findDeviceFileByHash(audiobook.contentHashAlgorithm, audiobook.contentHash)?.libraryBookId
                    if (existingId != null) {
                        val bookId = attachAudiobookTo(existingId, audiobook)
                        AddedLibraryFile(bookId, isNewBook = reviveDeletedBook(bookId, BookType.AUDIOBOOK.value, format = null))
                    } else {
                        AddedLibraryFile(createAudiobook(audiobook), isNewBook = true)
                    }
                }.onSuccess {
                    audiobook.tracks.forEach { track -> deleteQuietly(track.stagedPath) }
                }
            }
        }
    }

    override suspend fun reconcileInterruptedImports() {
        importMutex.withLock {
            withContext(NonCancellable) { databaseExecutor.executeDatabaseOperation { settleJournal() } }
        }
    }

    override suspend fun findBookWithDeviceFile(algorithm: String, hash: String): String? {
        findDeviceFileByHash(algorithm, hash)?.let { return it.libraryBookId }
        if (algorithm != CONTENT_HASH_ALGORITHM) return null

        // Two conversions of the same source can have different EPUB bytes.
        val book = libraryBooksDatabase.findLibraryBookBySourceHash(algorithm, hash)
            ?.takeIf { it.deletedAt == null } ?: return null
        val file = deviceFilesDatabase.getDeviceFile(book.libraryBookId, BookType.EBOOK.value) ?: return null
        return book.libraryBookId.takeIf { fileStore.exists(file.filePath) }
    }

    /**
     * Must hold [importMutex], so no import of this process is between its journal entry and
     * its rows. An entry whose device-file row exists was committed; the rest never were.
     */
    private suspend fun settleJournal() {
        importJournal.getAll().forEach { entry ->
            val committed = deviceFilesDatabase.getDeviceFile(entry.libraryBookId, entry.mediaType)
                ?.filePath == entry.libraryPath
            if (!committed) {
                deleteQuietly(entry.libraryPath)
                // The cover belongs to the book this import was creating. A book that is
                // there owns its cover, whoever wrote it.
                val coverPath = entry.coverPath
                if (coverPath != null && libraryBooksDatabase.getLibraryBookById(entry.libraryBookId) == null) {
                    deleteQuietly(coverPath)
                }
            }
            importJournal.clear(entry.entryId)
        }
    }

    /**
     * Records the move before it happens and forgets it once [commit] has written the rows.
     * A failure here undoes its own work, so the entry is forgotten then too; only a process
     * that dies in between leaves it for [settleJournal].
     */
    private suspend fun <T> journaled(
        libraryBookId: String,
        mediaType: String,
        libraryPath: String,
        coverPath: String?,
        keepEntryOnFailure: () -> Boolean = { false },
        commit: suspend () -> T,
    ): T {
        val entryId = Uuid.random().toString()
        importJournal.record(
            LibraryImportJournalEntry(
                entryId = entryId,
                libraryBookId = libraryBookId,
                mediaType = mediaType,
                libraryPath = libraryPath,
                coverPath = coverPath,
                createdAt = Clock.System.now().toEpochMilliseconds(),
            ),
        )
        // Only an exception is undone by the import itself. Anything else that stops it here
        // is the process going away, and the entry must still be there afterwards.
        val result = try {
            commit()
        } catch (exception: Exception) {
            // A folder that kept a track nothing could move back stays journaled, so settleJournal sweeps it if no retry commits it (QA-BUG-2214).
            if (!keepEntryOnFailure()) forget(entryId)
            throw exception
        }
        forget(entryId)
        return result
    }

    private suspend fun forget(entryId: String) {
        try {
            importJournal.clear(entryId)
        } catch (_: Exception) {
            // The rows decide what the entry means, so one that stays is settled correctly later.
        }
    }

    override fun observeLibrary(): Flow<List<LibraryBookRecord>> = combine(
        libraryBooksDatabase.observeLibraryBooks(),
        deviceFilesDatabase.observeAllDeviceFiles(),
        cloudFilesDatabase.observeFileStates(),
        cloudFilesDatabase.observeContentNoticeBookIds(),
        audioTracksDatabase.observeAllTracks(),
    ) { books, deviceFiles, parrotFiles, noticeBookIds, tracks ->
        val deviceFilesByBook = deviceFiles.groupBy(DeviceFileEntity::libraryBookId)
        val parrotFilesByBook = parrotFiles.groupBy(CloudBookFileEntity::libraryBookId)
        val tracksByBook = tracks.groupBy(LibraryAudioTrackEntity::libraryBookId)
        books.map { book ->
            book.toRecord(
                deviceFiles = deviceFilesByBook[book.libraryBookId].orEmpty(),
                parrotFiles = parrotFilesByBook[book.libraryBookId].orEmpty(),
                hasContentNotice = book.libraryBookId in noticeBookIds,
                tracks = tracksByBook[book.libraryBookId].orEmpty(),
            )
        }
    }

    override fun observeLibraryBookIds(): Flow<Set<String>> = libraryBooksDatabase.observeLibraryBooks()
        .map { books -> books.mapTo(HashSet()) { book -> book.libraryBookId } }
        .distinctUntilChanged()

    override suspend fun getLibraryBook(libraryBookId: String): LibraryBookRecord? {
        val book = libraryBooksDatabase.getLibraryBookById(libraryBookId) ?: return null
        if (book.deletedAt != null) return null
        return book.toRecord(
            deviceFiles = deviceFilesDatabase.getDeviceFiles(libraryBookId),
            parrotFiles = cloudFilesDatabase.getFileStates(libraryBookId),
            hasContentNotice = libraryBookId in cloudFilesDatabase.observeContentNoticeBookIds().first(),
            tracks = audioTracksDatabase.getTracks(libraryBookId),
        )
    }

    override suspend fun isInParrotCloud(libraryBookId: String): Boolean =
        libraryBooksDatabase.getLibraryBookById(libraryBookId)?.let { it.remoteRevision != null && it.deletedAt == null } == true

    override suspend fun deleteBookFromDevice(libraryBookId: String): CompletableResult {
        return databaseExecutor.executeDatabaseOperation {
            val book = libraryBooksDatabase.getLibraryBookById(libraryBookId)
            val files = deviceFilesDatabase.getDeviceFiles(libraryBookId)
            libraryBooksDatabase.deleteBookFromDevice(libraryBookId)
            // Files go after the rows, so a failed delete leaves an orphan file, never a
            // row pointing at a missing file.
            files.forEach { file -> fileStore.delete(file.filePath) }
            book?.coverPath?.let { coverPath -> fileStore.delete(coverPath) }
            Unit
        }
    }

    override suspend fun keepDeviceFilesAsImports(libraryBookId: String): CompletableResult {
        return databaseExecutor.executeDatabaseOperation {
            // Only copies that came from Parrot Cloud are at risk from its removal. A
            // catalogue download keeps its origin, so it is never backed up automatically.
            deviceFilesDatabase.getDeviceFiles(libraryBookId)
                .filter { file -> file.origin == DeviceFileEntity.ORIGIN_CLOUD_DOWNLOAD }
                .forEach { file ->
                    deviceFilesDatabase.upsertDeviceFile(file.copy(origin = DeviceFileEntity.ORIGIN_IMPORT))
                }
        }
    }

    private suspend fun findBookWithContent(algorithm: String, hash: String): String? {
        deviceFilesDatabase.findByContentHash(algorithm, hash)?.let { file ->
            return file.libraryBookId
        }
        cloudFilesDatabase.findFileStateByHash(algorithm, hash)
            ?.libraryBookId
            ?.takeIf { bookId -> libraryBooksDatabase.getLibraryBookById(bookId) != null }
            ?.let { bookId -> return bookId }
        return libraryBooksDatabase.findLibraryBookBySourceHash(algorithm, hash)?.libraryBookId
    }

    /**
     * A book Parrot Cloud deleted (a pulled deletion) stays as a hidden row with its files. Importing its file
     * again brings it back: the row is alive again and its upsert is based on the revision the deletion made,
     * so the server accepts it and clears its own deleted_at. True when the book came back.
     */
    private suspend fun reviveDeletedBook(libraryBookId: String, mediaType: String, format: String?): Boolean {
        val book = libraryBooksDatabase.getLibraryBookById(libraryBookId)?.takeIf { it.deletedAt != null } ?: return false
        val deviceFile = deviceFilesDatabase.getDeviceFile(libraryBookId, mediaType) ?: return false
        val revived = book.copy(deletedAt = null)
        libraryBooksDatabase.insertImportedBook(
            book = revived,
            file = deviceFile,
            outboxEntry = SyncOutboxEntry.new(
                entityType = SyncOutboxEntry.ENTITY_TYPE_LIBRARY_BOOK,
                entityId = libraryBookId,
                operation = SyncOutboxEntry.OPERATION_UPSERT,
                payload = LibraryBookJsonCodec.encodeRevival(revived, format = format),
                baseRevision = book.remoteRevision,
            ),
        )
        return true
    }

    private suspend fun attachToExistingBook(libraryBookId: String, file: ImportedFileCandidate): String {
        // Re-importing a file the book already has is a no-op; a row whose file is gone takes this one.
        val existing = deviceFilesDatabase.getDeviceFile(libraryBookId, file.mediaType)
        if (existing != null && fileStore.exists(existing.filePath)) {
            return libraryBookId
        }
        val destination = fileStore.libraryFilePath(libraryBookId, file.mediaType, file.kind.value)
        journaled(libraryBookId, file.mediaType, destination, coverPath = null) {
            var moved = false
            try {
                fileStore.moveToImportedStore(file.stagedPath, destination)
                moved = true
                deviceFilesDatabase.upsertDeviceFile(file.toDeviceFile(libraryBookId, destination))
            } catch (exception: Exception) {
                undoMove(moved, destination, file.stagedPath)
                throw exception
            }
        }
        restoreMissingCover(libraryBookId, file.metadata.coverBytes)
        return libraryBookId
    }

    /** A restore brings back the book's row but not its cover file; the re-imported file has it. */
    private suspend fun restoreMissingCover(libraryBookId: String, coverBytes: ByteArray?) {
        val book = libraryBooksDatabase.getLibraryBookById(libraryBookId) ?: return
        val coverPath = book.coverPath ?: return
        if (coverBytes == null || fileStore.exists(coverPath)) return
        try {
            libraryBooksDatabase.upsertLibraryBook(book.copy(coverPath = fileStore.writeCover(libraryBookId, coverBytes)))
        } catch (_: Exception) {
            // The book file is in; its initials stand in for the cover.
        }
    }

    private suspend fun createBook(file: ImportedFileCandidate): String {
        val libraryBookId = bookIdFor(file.contentHashAlgorithm, file.sourceContentHash)
        val revision = revivedRevision(libraryBookId)
        val destination = fileStore.libraryFilePath(libraryBookId, file.mediaType, file.kind.value)
        val coverBytes = file.metadata.coverBytes
        journaled(
            libraryBookId = libraryBookId,
            mediaType = file.mediaType,
            libraryPath = destination,
            coverPath = coverBytes?.let { fileStore.coverPath(libraryBookId) },
        ) {
            var coverPath: String? = null
            var moved = false
            try {
                coverPath = coverBytes?.let { bytes -> fileStore.writeCover(libraryBookId, bytes) }
                fileStore.moveToImportedStore(file.stagedPath, destination)
                moved = true
                val book = LibraryBookEntity(
                    libraryBookId = libraryBookId,
                    title = file.metadata.title,
                    author = file.metadata.author,
                    description = file.metadata.description,
                    coverPath = coverPath,
                    publicationDate = file.metadata.publicationDate,
                    sourceContentHash = file.sourceContentHash,
                    sourceContentHashAlgorithm = file.contentHashAlgorithm,
                    addedAt = now(),
                    remoteRevision = revision,
                    metadataJson = LibraryBookMetadataJson.encode(isbn = file.metadata.isbn),
                )
                val deviceFile = file.toDeviceFile(libraryBookId, destination)
                // Every origin syncs the book's details the same way. Only the file differs:
                // a catalogue download is never uploaded automatically.
                libraryBooksDatabase.insertImportedBook(
                    book = book,
                    file = deviceFile,
                    outboxEntry = SyncOutboxEntry.new(
                        entityType = SyncOutboxEntry.ENTITY_TYPE_LIBRARY_BOOK,
                        entityId = libraryBookId,
                        operation = SyncOutboxEntry.OPERATION_UPSERT,
                        payload = LibraryBookJsonCodec.encode(
                            book,
                            format = file.kind.value,
                            revive = true.takeIf { revision != null || file.allowCloudRevival },
                        ),
                        baseRevision = revision,
                    ),
                )
            } catch (exception: Exception) {
                undoMove(moved, destination, file.stagedPath)
                coverPath?.let { path -> deleteQuietly(path) }
                throw exception
            }
        }
        return libraryBookId
    }

    /** Re-adding tracks the book already has is a no-op; a row whose folder is gone takes these. */
    private suspend fun attachAudiobookTo(libraryBookId: String, audiobook: ImportedAudiobookCandidate): String {
        checkNotNull(libraryBooksDatabase.getLibraryBookById(libraryBookId)) { "No library book $libraryBookId" }
        val mediaType = BookType.AUDIOBOOK.value
        val existing = deviceFilesDatabase.getDeviceFile(libraryBookId, mediaType)
        if (existing != null && fileStore.exists(existing.filePath)) return libraryBookId
        // A stale row names the same folder, so it would make a half-done import look committed.
        if (existing != null) deviceFilesDatabase.deleteDeviceFile(libraryBookId, mediaType)
        val folder = fileStore.libraryFolderPath(libraryBookId, mediaType)
        var folderKept = false
        journaled(libraryBookId, mediaType, folder, coverPath = null, keepEntryOnFailure = { folderKept }) {
            val moved = mutableListOf<ImportedAudioTrack>()
            try {
                val trackRows = moveTracksInto(folder, libraryBookId, audiobook, moved)
                audioTracksDatabase.attachAudiobook(audiobook.toDeviceFile(libraryBookId, folder), trackRows)
            } catch (exception: Exception) {
                folderKept = !putTracksBack(folder, moved)
                throw exception
            }
        }
        restoreMissingCover(libraryBookId, audiobook.metadata.coverBytes)
        return libraryBookId
    }

    private suspend fun createAudiobook(audiobook: ImportedAudiobookCandidate): String {
        val libraryBookId = bookIdFor(audiobook.contentHashAlgorithm, audiobook.contentHash)
        val revision = revivedRevision(libraryBookId)
        val mediaType = BookType.AUDIOBOOK.value
        val folder = fileStore.libraryFolderPath(libraryBookId, mediaType)
        val coverBytes = audiobook.metadata.coverBytes
        var folderKept = false
        journaled(
            libraryBookId = libraryBookId,
            mediaType = mediaType,
            libraryPath = folder,
            coverPath = coverBytes?.let { fileStore.coverPath(libraryBookId) },
            keepEntryOnFailure = { folderKept },
        ) {
            var coverPath: String? = null
            val moved = mutableListOf<ImportedAudioTrack>()
            try {
                coverPath = coverBytes?.let { bytes -> fileStore.writeCover(libraryBookId, bytes) }
                val trackRows = moveTracksInto(folder, libraryBookId, audiobook, moved)
                val book = LibraryBookEntity(
                    libraryBookId = libraryBookId,
                    title = audiobook.metadata.title,
                    author = audiobook.metadata.author,
                    coverPath = coverPath,
                    sourceContentHash = audiobook.contentHash,
                    sourceContentHashAlgorithm = audiobook.contentHashAlgorithm,
                    addedAt = now(),
                    remoteRevision = revision,
                    metadataJson = LibraryBookMetadataJson.encode(
                        isbn = null,
                        narrator = audiobook.metadata.narrator,
                        series = audiobook.metadata.series,
                        seriesPart = audiobook.metadata.seriesPart,
                    ),
                )
                audioTracksDatabase.insertImportedAudiobook(
                    book = book,
                    file = audiobook.toDeviceFile(libraryBookId, folder),
                    tracks = trackRows,
                    outboxEntry = SyncOutboxEntry.new(
                        entityType = SyncOutboxEntry.ENTITY_TYPE_LIBRARY_BOOK,
                        entityId = libraryBookId,
                        operation = SyncOutboxEntry.OPERATION_UPSERT,
                        // No ebook: cloud_books.format stays NULL (docs/library-audiobooks-plan.md).
                        payload = LibraryBookJsonCodec.encode(
                            book,
                            format = null,
                            revive = true.takeIf { revision != null || audiobook.metadata.origin == DeviceFileEntity.ORIGIN_IMPORT },
                        ),
                        baseRevision = revision,
                    ),
                )
            } catch (exception: Exception) {
                folderKept = !putTracksBack(folder, moved)
                coverPath?.let { path -> deleteQuietly(path) }
                throw exception
            }
        }
        return libraryBookId
    }

    /**
     * The same file imported again after its book was deleted has the same id: the book comes back
     * on the revision Parrot Cloud holds, so the server takes the upsert instead of answering `conflict`,
     * and what was saved against its id (highlights, notes) is there again.
     */
    private suspend fun revivedRevision(libraryBookId: String): Long? =
        libraryBooksDatabase.getLibraryBookById(libraryBookId)?.remoteRevision

    /** Builds before 2026-11 tagged an audiobook's track-list hash like a file's bytes; those rows are still on devices. */
    private suspend fun findDeviceFileByHash(algorithm: String, hash: String): DeviceFileEntity? =
        deviceFilesDatabase.findByContentHash(algorithm, hash)
            ?: if (algorithm == AUDIOBOOK_CONTENT_HASH_ALGORITHM) deviceFilesDatabase.findByContentHash(CONTENT_HASH_ALGORITHM, hash) else null

    /** The id of the book whose file has this fingerprint, in the library of the current owner. */
    private suspend fun bookIdFor(algorithm: String, hash: String): String =
        BookFingerprintId.bookIdFor(bookIdOwner.namespace(), algorithm, hash)

    /** Moves each track to `folder/0001.ext`..., noting each in [moved] as it lands. */
    private suspend fun moveTracksInto(
        folder: String,
        libraryBookId: String,
        audiobook: ImportedAudiobookCandidate,
        moved: MutableList<ImportedAudioTrack>,
    ): List<LibraryAudioTrackEntity> = audiobook.tracks.mapIndexed { index, track ->
        val fileName = audioTrackFileName(index, track.extension)
        fileStore.moveToImportedStore(track.stagedPath, "$folder/$fileName")
        moved += track
        LibraryAudioTrackEntity(
            libraryBookId = libraryBookId,
            trackIndex = index,
            fileName = fileName,
            sizeBytes = track.sizeBytes,
            contentHash = track.contentHash,
            durationMs = null,
        )
    }

    /** [undoMove] for a folder: moved tracks go back to staging for a retry, then the folder goes. */
    private suspend fun putTracksBack(folder: String, moved: List<ImportedAudioTrack>): Boolean {
        var allBack = true
        moved.forEachIndexed { index, track ->
            try {
                fileStore.moveToImportedStore("$folder/${audioTrackFileName(index, track.extension)}", track.stagedPath)
            } catch (_: Exception) {
                allBack = false
            }
        }
        // A track that could not go back (its copy hit the space check) stays in the folder: deleting it would lose the file (QA-BUG-2123).
        if (allBack) deleteQuietly(folder)
        return allBack
    }

    private fun ImportedAudiobookCandidate.toDeviceFile(libraryBookId: String, folder: String) =
        DeviceFileEntity(
            libraryBookId = libraryBookId,
            mediaType = BookType.AUDIOBOOK.value,
            filePath = folder,
            fileSize = fileSize,
            contentHash = contentHash,
            contentHashAlgorithm = contentHashAlgorithm,
            origin = metadata.origin,
            addedAt = now(),
            kind = null,
        )

    /**
     * Leaves no library file without a row. A finished move is put back in staging, so the
     * bytes are there for a retry; a move that failed part-way has its leftovers deleted.
     * No row points at [libraryPath] yet, so nothing else can be using it.
     */
    private suspend fun undoMove(moved: Boolean, libraryPath: String, stagedPath: String) {
        if (!moved) {
            deleteQuietly(libraryPath)
            return
        }
        try {
            fileStore.moveToImportedStore(libraryPath, stagedPath)
        } catch (_: Exception) {
            deleteQuietly(libraryPath)
        }
    }

    /** Cleanup must not turn a finished import into a failure, or hide the real one. */
    private suspend fun deleteQuietly(path: String) {
        try {
            fileStore.delete(path)
        } catch (_: Exception) {
        }
    }

    private fun ImportedFileCandidate.toDeviceFile(libraryBookId: String, path: String) =
        DeviceFileEntity(
            libraryBookId = libraryBookId,
            mediaType = mediaType,
            filePath = path,
            fileSize = fileSize,
            contentHash = contentHash,
            contentHashAlgorithm = contentHashAlgorithm,
            origin = origin,
            addedAt = now(),
            kind = kind.value,
        )

    private suspend fun LibraryBookEntity.toRecord(
        deviceFiles: List<DeviceFileEntity>,
        parrotFiles: List<CloudBookFileEntity>,
        hasContentNotice: Boolean,
        tracks: List<LibraryAudioTrackEntity>,
    ): LibraryBookRecord {
        // Android Auto Backup restores the rows but not files/library (QA-BUG-0103).
        val (present, missing) = deviceFiles.partition { file -> fileStore.exists(file.filePath) }
        return LibraryBookRecord(
            libraryBookId = libraryBookId,
            title = title,
            author = author,
            description = description,
            coverPath = coverPath,
            publicationDate = publicationDate,
            addedAt = addedAt,
            lastOpenedAt = lastOpenedAt,
            deviceFiles = present,
            parrotFiles = parrotFiles,
            missingDeviceFiles = missing,
            isbn = LibraryBookMetadataJson.isbn(metadataJson),
            hasContentNotice = hasContentNotice,
            audioTrackDurationsMs = tracks.durationsMsWhenAllMeasured(),
            audioTrackCount = tracks.size.takeIf { it > 0 },
            narrator = LibraryBookMetadataJson.narrator(metadataJson),
            series = LibraryBookMetadataJson.series(metadataJson),
            seriesPart = LibraryBookMetadataJson.seriesPart(metadataJson),
        )
    }

    private fun now(): String = Clock.System.now().toString()
}

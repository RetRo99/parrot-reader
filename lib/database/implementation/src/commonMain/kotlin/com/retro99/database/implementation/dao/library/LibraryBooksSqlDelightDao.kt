package com.retro99.database.implementation.dao.library

import kotlin.time.Clock
import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import com.retro99.base.book.BookFingerprintId
import com.retro99.database.api.library.DeviceFileEntity
import com.retro99.database.api.library.KeptServerBook
import com.retro99.database.api.library.LibraryAudioTrackEntity
import com.retro99.database.api.library.LibraryBookEntity
import com.retro99.database.api.library.LibraryBookRedirects
import com.retro99.base.nowMillis
import com.retro99.database.api.shelves.ShelfSyncRow
import com.retro99.database.api.sync.SyncOutboxEntry
import com.retro99.database.implementation.AppDatabase
import com.retro99.database.implementation.DatabaseManager
import com.retro99.database.implementation.Device_files
import com.retro99.database.implementation.Library_audio_tracks
import com.retro99.database.implementation.Library_books
import com.retro99.database.implementation.Sync_outbox
import com.retro99.database.implementation.toResolvedPath
import com.retro99.database.implementation.toStoredPath
import com.retro99.database.implementation.dao.cast.deleteCastRows
import com.retro99.database.implementation.dao.cast.mergeCastRows
import com.retro99.database.implementation.dao.links.mergeLibraryCopyLinks
import com.retro99.database.implementation.dao.pen.movePenStrokes
import com.retro99.database.implementation.dao.pen.queueDelete
import com.retro99.database.implementation.dao.sync.enqueue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.jsonObject

internal class LibraryBooksSqlDelightDao(
    private val databaseManager: DatabaseManager,
) {
    private val database get() = databaseManager.getDatabase()

    suspend fun upsertLibraryBook(book: LibraryBookEntity) = databaseManager.write {
        database.upsertLibraryBookRow(book)
    }

    fun observeLibraryBooks(): Flow<List<LibraryBookEntity>> =
        databaseManager.observe { libraryBookQueries.observeLibraryBooks().asFlow().mapToList(Dispatchers.IO) }
            .map { rows -> rows.map { row -> row.toEntity() } }

    suspend fun getLibraryBookById(libraryBookId: String): LibraryBookEntity? =
        databaseManager.read {
            libraryBookQueries.getLibraryBookById(libraryBookId)
                .executeAsOneOrNull()
                ?.toEntity()
        }

    suspend fun findLibraryBookBySourceHash(algorithm: String, hash: String): LibraryBookEntity? =
        databaseManager.read {
            libraryBookQueries.findLibraryBookBySourceHash(algorithm, hash)
                .executeAsOneOrNull()
                ?.toEntity()
        }

    suspend fun countLibraryBooksWithDeviceFiles(): Int = databaseManager.read {
        libraryBookQueries.countLibraryBooksWithDeviceFiles().executeAsOne().toInt()
    }

    suspend fun updateLastOpenedAt(libraryBookId: String, lastOpenedAt: String) =
        databaseManager.write {
            database.libraryBookQueries.updateLastOpenedAt(lastOpenedAt, libraryBookId)
        }

    suspend fun insertImportedBook(
        book: LibraryBookEntity,
        file: DeviceFileEntity,
        outboxEntry: SyncOutboxEntry,
    ) = databaseManager.write {
        database.insertBookRows(book, file, outboxEntry)
    }

    suspend fun deleteBookFromDevice(libraryBookId: String) = databaseManager.write {
        database.deleteBookFromDeviceRows(libraryBookId)
    }

    suspend fun keepServerBook(kept: KeptServerBook) = databaseManager.write {
        database.keepServerBookRows(kept)
    }

    suspend fun insertImportedAudiobook(
        book: LibraryBookEntity,
        file: DeviceFileEntity,
        tracks: List<LibraryAudioTrackEntity>,
        outboxEntry: SyncOutboxEntry,
    ) = databaseManager.write {
        database.insertImportedAudiobookRows(book, file, tracks, outboxEntry)
    }

    suspend fun attachAudiobook(file: DeviceFileEntity, tracks: List<LibraryAudioTrackEntity>) =
        databaseManager.write { database.attachAudiobookRows(file, tracks) }

    fun observeAllTracks(): Flow<List<LibraryAudioTrackEntity>> =
        databaseManager.observe { libraryAudioTrackQueries.observeAllTracks().asFlow().mapToList(Dispatchers.IO) }
            .map { rows -> rows.map { row -> row.toEntity() } }

    suspend fun getTracks(libraryBookId: String): List<LibraryAudioTrackEntity> = databaseManager.read {
        libraryAudioTrackQueries.getTracksForBook(libraryBookId).executeAsList().map { row -> row.toEntity() }
    }

    suspend fun setTrackDuration(libraryBookId: String, trackIndex: Int, durationMs: Long) =
        databaseManager.write {
            database.libraryAudioTrackQueries.setTrackDuration(durationMs, libraryBookId, trackIndex.toLong())
        }

    fun observeAllDeviceFiles(): Flow<List<DeviceFileEntity>> =
        databaseManager.observe { deviceFileQueries.observeAllDeviceFiles().asFlow().mapToList(Dispatchers.IO) }
            .map { rows -> rows.map { row -> row.toEntity() } }

    suspend fun getDeviceFiles(libraryBookId: String): List<DeviceFileEntity> =
        databaseManager.read {
            deviceFileQueries.getDeviceFilesForBook(libraryBookId)
                .executeAsList()
                .map { row -> row.toEntity() }
        }

    suspend fun getDeviceFile(libraryBookId: String, mediaType: String): DeviceFileEntity? =
        databaseManager.read {
            deviceFileQueries.getDeviceFile(libraryBookId, mediaType)
                .executeAsOneOrNull()
                ?.toEntity()
        }

    suspend fun findDeviceFileByHash(algorithm: String, hash: String): DeviceFileEntity? =
        databaseManager.read {
            deviceFileQueries.findDeviceFileByHash(algorithm, hash)
                .executeAsOneOrNull()
                ?.toEntity()
        }

    suspend fun upsertDeviceFile(file: DeviceFileEntity) = databaseManager.write {
        database.upsertDeviceFileRow(file)
    }

    suspend fun deleteDeviceFile(libraryBookId: String, mediaType: String) =
        databaseManager.write {
            database.deleteDeviceFileRows(libraryBookId, mediaType)
        }

    suspend fun setOriginForBook(libraryBookId: String, origin: String) =
        databaseManager.write {
            database.deviceFileQueries.setOriginForBook(origin, libraryBookId)
        }

    suspend fun mergeLibraryBook(fromId: String, intoId: String): List<String> =
        databaseManager.write {
            database.mergeLibraryBookRows(fromId = fromId, intoId = intoId)
        }

    suspend fun renameLibraryBook(fromId: String, intoId: String, firstUpsert: SyncOutboxEntry): List<String> =
        databaseManager.write {
            renameLibraryBookRows(
                fromId = fromId,
                intoId = intoId,
                firstUpsert = firstUpsert,
                localProfileId = databaseManager.getCurrentUserId(),
            )
        }
}

/**
 * Gives a book a new id in one transaction. The book is copied to the new id as a book the server has not
 * seen (no revision) and [firstUpsert] queues it; then the merge moves everything keyed by the old id.
 * When [intoId] already exists this is the plain merge. Device files stay where they are: their rows
 * hold the paths.
 */
internal fun AppDatabase.renameLibraryBookRows(
    fromId: String,
    intoId: String,
    firstUpsert: SyncOutboxEntry,
    localProfileId: String? = null,
): List<String> {
    if (fromId == intoId) return emptyList()
    return transactionWithResult {
        val from = libraryBookQueries.getLibraryBookById(fromId).executeAsOneOrNull() ?: return@transactionWithResult emptyList()
        val isNewId = libraryBookQueries.getLibraryBookById(intoId).executeAsOneOrNull() == null
        if (isNewId) upsertLibraryBookRow(from.toEntity().copy(libraryBookId = intoId, remoteRevision = null))
        val newest = if (isNewId) syncOutboxQueries.getLatestLibraryBookMutation(fromId).executeAsOneOrNull() else null
        val pendingPayload = newest
            ?.takeIf { it.cloud_user_id == null && it.state == SyncOutboxEntry.STATE_PENDING && it.operation == SyncOutboxEntry.OPERATION_UPSERT }
            ?.let { runCatching { Json.parseToJsonElement(it.payload).jsonObject }.getOrNull() }
        val inheritsRevival = pendingPayload?.get("revive") == JsonPrimitive(true)
        val keepsLegacyImport = newest != null && pendingPayload != null && "revive" !in pendingPayload &&
            isUnmarkedProfileImport(from, newest, pendingPayload, localProfileId)
        val redundant = mergeLibraryBookRows(fromId, intoId)
        if (isNewId) {
            // The merge removed the old pending write. Keep its intent without upgrading old implicit imports to explicit revivals.
            val upsert = if (inheritsRevival || keepsLegacyImport) {
                val payload = Json.parseToJsonElement(firstUpsert.payload).jsonObject
                val renamedPayload = if (inheritsRevival) payload + ("revive" to JsonPrimitive(true)) else payload - "revive"
                firstUpsert.copy(payload = JsonObject(renamedPayload).toString())
            } else {
                firstUpsert
            }
            syncOutboxQueries.enqueue(upsert)
        }
        redundant
    }
}

/** Before the flag, a fresh unassigned import used the profile ID and a payload with no base revision. */
private fun AppDatabase.isUnmarkedProfileImport(
    book: Library_books,
    mutation: Sync_outbox,
    payload: JsonObject,
    localProfileId: String?,
): Boolean {
    if (localProfileId == null || book.remote_revision != null || mutation.base_revision != null ||
        mutation.attempt_count != 0L || mutation.local_generation != 0L
    ) return false
    val algorithm = book.source_content_hash_algorithm ?: return false
    val hash = book.source_content_hash ?: return false
    val profileBookId = BookFingerprintId.bookIdFor(BookFingerprintId.profileNamespace(localProfileId), algorithm, hash)
    if (book.library_book_id != profileBookId || payload["library_book_id"] != JsonPrimitive(profileBookId) ||
        payload["source_content_hash_algorithm"] != JsonPrimitive(algorithm) ||
        payload["source_content_hash"] != JsonPrimitive(hash) || payload["remote_revision"] != JsonNull
    ) return false
    // A converted book has its original fingerprint above, but its device file hashes the stored EPUB.
    return deviceFileQueries.getDeviceFilesForBook(profileBookId).executeAsList().any { file ->
        file.origin == DeviceFileEntity.ORIGIN_IMPORT || file.origin == DeviceFileEntity.ORIGIN_CATALOGUE_DOWNLOAD
    }
}

/**
 * Applies the merge rules in one transaction. Returns the paths of `fromId` device
 * files that `intoId` already had a copy of, for the caller to delete after commit.
 */
internal fun AppDatabase.mergeLibraryBookRows(fromId: String, intoId: String): List<String> {
    if (fromId == intoId) return emptyList()
    return transactionWithResult {
        // After the outermost commit, still inside the write lock: a save of a reader open on [fromId] is serialised after it and
        // follows it, and a merge that rolls back records nothing.
        afterCommit { LibraryBookRedirects.record(fromId, intoId) }
        // position: the most recently updated row wins.
        val fromPosition = positionQueries.getPositionByBookUuid(fromId).executeAsOneOrNull()
        val intoPosition = positionQueries.getPositionByBookUuid(intoId).executeAsOneOrNull()
        if (fromPosition != null) {
            val fromIsNewer = intoPosition == null ||
                (fromPosition.updated_at ?: "") > (intoPosition.updated_at ?: "")
            if (fromIsNewer) {
                if (intoPosition != null) positionQueries.deletePosition(intoId)
                positionQueries.moveBookPosition(intoId, intoId, fromId)
            } else {
                positionQueries.deletePosition(fromId)
            }
        }
        positionQueries.deleteRemotePosition(fromId)

        favoriteQueries.mergeFavorite(intoId, fromId)
        favoriteQueries.deleteFavorite(fromId)
        userShelfQueries.mergeShelfBooks(intoId = intoId, fromId = fromId)
        userShelfQueries.deleteShelfBooksForBook(fromId)
        userShelfQueries.mergeTags(intoId = intoId, fromId = fromId)
        userShelfQueries.deleteTagsForBook(fromId)
        bookOverrideQueries.mergeOverride(intoId = intoId, fromId = fromId)
        bookOverrideQueries.deleteOverridesForBook(fromId)
        savedItemQueries.moveSavedItems(intoUuid = intoId, intoKey = "library:$intoId", fromUuid = fromId, fromKey = "library:$fromId")
        readingSessionQueries.moveReadingSessions(intoId, fromId)
        sessionRecapQueries.moveRecaps(intoId, fromId)
        movePenStrokes(fromId, intoId)
        mergeBookKeyedLocalRows(fromId, intoId)

        val redundantPaths = mutableListOf<String>()
        val intoMediaTypes = deviceFileQueries.getDeviceFilesForBook(intoId)
            .executeAsList()
            .mapTo(mutableSetOf()) { file -> file.media_type }
        deviceFileQueries.getDeviceFilesForBook(fromId).executeAsList().forEach { file ->
            if (file.media_type in intoMediaTypes) {
                redundantPaths += file.file_path.toResolvedPath()
                deleteDeviceFileRows(fromId, file.media_type)
            } else {
                deviceFileQueries.moveDeviceFile(intoId, fromId, file.media_type)
                // An audiobook's tracks belong to its device file.
                if (file.media_type == AUDIOBOOK) libraryAudioTrackQueries.moveTracks(intoId, fromId)
            }
        }

        // Cast ids are per book: the two casts cannot be joined, so the survivor keeps its own, or takes the merged-away book's when it has none.
        mergeCastRows(fromId, intoId)
        cloudBookFileStateQueries.deleteCloudBookFileStatesForBook(fromId)
        cloudFileTransferQueries.moveNonTerminalTransfers(intoId, fromId)
        cloudFileTransferQueries.deleteTransfersForBook(fromId)

        mergeLibraryCopyLinks(fromId, intoId)
        mergeLinkedCopyWrites(fromId, intoId)

        // Where the book was acquired from follows it. Both books acquired from the same
        // publication with the same bytes is one fact, so the older row stays.
        catalogueBookSourceQueries.moveCatalogueBookSources(intoId, fromId)
        val acquiredFrom = mutableSetOf<Triple<String, String, String>>()
        catalogueBookSourceQueries.getCatalogueBookSourcesForBook(intoId).executeAsList().forEach { source ->
            if (!acquiredFrom.add(Triple(source.source_id, source.publication_key, source.content_hash))) {
                catalogueBookSourceQueries.deleteCatalogueBookSource(source.id)
            }
        }
        catalogueAcquisitionQueries.moveCatalogueAcquisitionsToBook(intoId, fromId)

        // Book ids are UUIDs, so an occurrence in a payload or in an id like `shelf:<book>` can only be the id.
        syncOutboxQueries.getAllMutations().executeAsList().forEach { mutation ->
            val quotedFrom = "\"$fromId\""
            if (fromId !in mutation.entity_id && quotedFrom !in mutation.payload) return@forEach
            if (mutation.entity_type == SyncOutboxEntry.ENTITY_TYPE_LIBRARY_BOOK &&
                mutation.entity_id == fromId
            ) {
                // The server already has the surviving book; its upsert was the duplicate.
                syncOutboxQueries.deleteMutation(mutation.mutation_id)
                return@forEach
            }
            val isDecision = mutation.entity_type == SyncOutboxEntry.ENTITY_TYPE_BOOK_LINK_DECISION
            // A pair key names its two copies in sorted order, here and in the payload (QA-BUG-0557).
            val entityId = mutation.entity_id.replace(fromId, intoId).let { id ->
                if (isDecision) id.split('|').sorted().joinToString("|") else id
            }
            syncOutboxQueries.rewriteMutation(
                entity_id = entityId,
                payload = mutation.payload.replace(quotedFrom, "\"$intoId\"")
                    .let { payload -> if (isDecision) payload.replace(mutation.entity_id, entityId) else payload },
                mutation_id = mutation.mutation_id,
            )
        }

        // The survivor usually came from Parrot Cloud, which stores no cover or description.
        val fromBook = libraryBookQueries.getLibraryBookById(fromId).executeAsOneOrNull()
        val intoBook = libraryBookQueries.getLibraryBookById(intoId).executeAsOneOrNull()
        if (fromBook != null && intoBook != null) {
            upsertLibraryBookRow(
                intoBook.toEntity().copy(
                    coverPath = intoBook.cover_path ?: fromBook.cover_path,
                    description = intoBook.description ?: fromBook.description,
                    publicationDate = intoBook.publication_date ?: fromBook.publication_date,
                    addedAt = minOf(intoBook.added_at, fromBook.added_at),
                    lastOpenedAt = listOfNotNull(intoBook.last_opened_at, fromBook.last_opened_at)
                        .maxOrNull(),
                ),
                applyDeletion = false,
            )
        }
        libraryBookQueries.deleteLibraryBook(fromId)
        redundantPaths
    }
}

/**
 * The tables keyed by a library book id that hold device-local or per-device rows: they follow the book,
 * and a row both books have keeps the survivor's own. A new table with a book column must be added here
 * or named in `BookKeyedTablesTest`.
 */
private fun AppDatabase.mergeBookKeyedLocalRows(fromId: String, intoId: String) {
    syncedReadingQueries.moveToBook(intoId = intoId, fromId = fromId)
    syncedReadingQueries.deleteForBook(fromId)
    recapCloudSyncQueries.moveCursorsToBook(intoId = intoId, fromId = fromId)
    recapCloudSyncQueries.deleteCursorsForBook(fromId)
    sessionRecapQueries.moveRecapCloudBook(intoId = intoId, fromId = fromId)
    prepareActivityQueries.moveToBook(intoId = intoId, fromId = fromId)
    prepareActivityQueries.deleteForBook(fromId)
    ttsAutomaticPreparationQueries.moveHistoryToBook(intoId = intoId, fromId = fromId)
    ttsAutomaticPreparationQueries.deleteHistoryForBook(fromId)
    ttsAutomaticPreparationQueries.moveSkipsToBook(intoId = intoId, fromId = fromId)
    ttsAutomaticPreparationQueries.deleteSkipsForBook(fromId)
    ttsAutomaticPreparationQueries.moveSummaryToBook(intoId = intoId, fromId = fromId)
    ttsPreparationJobQueries.moveJobsToBook(intoId = intoId, fromId = fromId)
    ttsPreparationJobQueries.deleteJobsForBook(fromId)
    bookLengthQueries.moveToBook(intoId = intoId, fromId = fromId)
    bookLengthQueries.deleteForBook(fromId)
    cloudContentNoticeQueries.moveNoticesToBook(intoId = intoId, fromId = fromId)
    readwiseSentQueries.moveSentToBook(intoKey = "library:$intoId", fromKey = "library:$fromId")
    copyJobQueries.moveJobSourcesToBook(intoKey = "library:$intoId", fromKey = "library:$fromId")
    copyJobQueries.moveJobTargetsToBook(intoKey = "library:$intoId", fromKey = "library:$fromId")
}

/** A new book, its first device file and its outbox upsert in one transaction. */
internal fun AppDatabase.insertBookRows(
    book: LibraryBookEntity,
    file: DeviceFileEntity,
    outboxEntry: SyncOutboxEntry,
) {
    transaction {
        upsertLibraryBookRow(book)
        upsertDeviceFileRow(file)
        syncOutboxQueries.enqueue(outboxEntry)
    }
}

/** A new book, its audiobook device file, its tracks and its outbox upsert in one transaction. */
internal fun AppDatabase.insertImportedAudiobookRows(
    book: LibraryBookEntity,
    file: DeviceFileEntity,
    tracks: List<LibraryAudioTrackEntity>,
    outboxEntry: SyncOutboxEntry,
) {
    transaction {
        insertBookRows(book, file, outboxEntry)
        insertTrackRows(file.libraryBookId, tracks)
    }
}

/** An existing book's audiobook device file and its tracks; tracks it had before go. */
internal fun AppDatabase.attachAudiobookRows(file: DeviceFileEntity, tracks: List<LibraryAudioTrackEntity>) {
    transaction {
        upsertDeviceFileRow(file)
        insertTrackRows(file.libraryBookId, tracks)
    }
}

internal fun AppDatabase.insertTrackRows(libraryBookId: String, tracks: List<LibraryAudioTrackEntity>) {
    libraryAudioTrackQueries.deleteTracksForBook(libraryBookId)
    tracks.forEach { track ->
        require(track.libraryBookId == libraryBookId) { "A track of another book" }
        libraryAudioTrackQueries.insertTrack(
            library_book_id = libraryBookId,
            track_index = track.trackIndex.toLong(),
            file_name = track.fileName,
            size_bytes = track.sizeBytes,
            content_hash = track.contentHash,
            duration_ms = track.durationMs,
        )
    }
}

/** One device copy of a book; an audiobook's tracks go with it. */
internal fun AppDatabase.deleteDeviceFileRows(libraryBookId: String, mediaType: String) {
    transaction {
        deviceFileQueries.deleteDeviceFile(libraryBookId, mediaType)
        if (mediaType == AUDIOBOOK) libraryAudioTrackQueries.deleteTracksForBook(libraryBookId)
    }
}

private const val AUDIOBOOK = "audiobook"

internal fun Library_audio_tracks.toEntity() = LibraryAudioTrackEntity(
    libraryBookId = library_book_id,
    trackIndex = track_index.toInt(),
    fileName = file_name,
    sizeBytes = size_bytes,
    contentHash = content_hash,
    durationMs = duration_ms,
)

internal fun AppDatabase.deleteBookFromDeviceRows(libraryBookId: String) {
    transaction {
        // Read before the library row goes: Parrot Cloud still holding the book keeps the user's ink for its next download.
        val cloudKeepsIt = libraryBookQueries.getLibraryBookById(libraryBookId).executeAsOneOrNull()
            ?.let { row -> row.remote_revision != null && row.deleted_at == null } == true
        deviceFileQueries.deleteDeviceFilesForBook(libraryBookId)
        libraryAudioTrackQueries.deleteTracksForBook(libraryBookId)
        cloudBookFileStateQueries.deleteCloudBookFileStatesForBook(libraryBookId)
        cloudFileTransferQueries.deleteTransfersForBook(libraryBookId)
        libraryBookQueries.deleteLibraryBook(libraryBookId)
        // A reader still open on it must not write rows for it (QA-BUG-1110); recorded once the delete is committed.
        afterCommit { LibraryBookRedirects.recordDeleted(libraryBookId) }
        // The book can be downloaded from its catalogue again; a download still running is
        // not this book yet and is left alone.
        catalogueBookSourceQueries.deleteCatalogueBookSourcesForBook(libraryBookId)
        catalogueAcquisitionQueries.deleteCompletedCatalogueAcquisitionsForBook(libraryBookId)
        // Cast is read from this copy of the text: its characters, quotes and the user's corrections go with the copy.
        deleteCastRows(libraryBookId)
        sessionRecapQueries.deleteForRemovedBook(libraryBookId)
        bookLengthQueries.deleteForRemovedBook(libraryBookId)
        syncedReadingQueries.deleteForRemovedBook(libraryBookId)
        if (!cloudKeepsIt) {
            penStrokeQueries.deleteForRemovedBook(libraryBookId)
            tombstoneSavedItemsOfBook(libraryBookId, accountWide = false)
        }
        syncOutboxQueries.deletePendingMutationsForEntityAnyUser(
            entity_type = SyncOutboxEntry.ENTITY_TYPE_LIBRARY_BOOK,
            entity_id = libraryBookId,
        )
    }
}

/**
 * A book's deletion (its saved items tombstoned and queued, its ink dropped) happens once, on the save that turns a live or
 * unseen row into a deleted one; every later save of the row, such as a pull or an accepted push, leaves what was moved
 * into it alone. [applyDeletion] false for a merge that writes the survivor back: items and strokes just moved into a book
 * Parrot Cloud already deleted are the user's, not deleted by this write (QA-BUG-0487, 0876).
 */
internal fun AppDatabase.upsertLibraryBookRow(book: LibraryBookEntity, applyDeletion: Boolean = true) {
    // One transaction: a crash between the deleted row and its tombstoning would leave a deleted book whose live-to-deleted step never fires again.
    transaction {
        // Once committed, like recordDeleted: an upsert that rolls back leaves the book as it was. A tombstone keeps (or makes) the id deleted.
        afterCommit {
            if (book.deletedAt == null) LibraryBookRedirects.forgetDeleted(book.libraryBookId)
            else LibraryBookRedirects.recordDeleted(book.libraryBookId, persisted = true)
        }
        val wasDeleted = libraryBookQueries.getLibraryBookById(book.libraryBookId).executeAsOneOrNull()?.deleted_at != null
        libraryBookQueries.upsertLibraryBook(
            library_book_id = book.libraryBookId,
            title = book.title,
            author = book.author,
            description = book.description,
            cover_path = book.coverPath?.toStoredPath(),
            publication_date = book.publicationDate,
            source_content_hash = book.sourceContentHash,
            source_content_hash_algorithm = book.sourceContentHashAlgorithm,
            added_at = book.addedAt,
            last_opened_at = book.lastOpenedAt,
            remote_revision = book.remoteRevision,
            deleted_at = book.deletedAt,
            metadata_json = book.metadataJson,
        )
        // A position saved before its book arrived (for example by a pull) joins it now.
        positionQueries.linkPositionToLibraryBook(book.libraryBookId)
        // Parrot Cloud deleted the book for good: the ink on it has no copy to come back to.
        if (applyDeletion && book.deletedAt != null && !wasDeleted) {
            penStrokeQueries.selectSyncedIdsForBook(book.libraryBookId).executeAsList().forEach { strokeId ->
                queueDelete(strokeId, book.libraryBookId)
            }
            penStrokeQueries.deleteForBook(book.libraryBookId)
            tombstoneSavedItemsOfBook(book.libraryBookId, accountWide = true)
        }
    }
}

/**
 * The saved items of a book that is gone. Account-wide (Parrot Cloud deleted the book): every live item is tombstoned and
 * its delete queued. Otherwise (the book only leaves this device, signed out, in another account or before its first push):
 * only an item that was never pushed is tombstoned, with no delete queued and any pending upsert dropped; a synced item
 * may have been made on another phone, so it stays (owner, round 2).
 */
private fun AppDatabase.tombstoneSavedItemsOfBook(libraryBookId: String, accountWide: Boolean) {
    val now = Clock.System.now().toString()
    savedItemQueries.getLiveSavedItemIdsForBook(libraryBookId, "library:$libraryBookId").executeAsList().forEach { item ->
        if (!accountWide && item.remote_revision != null) return@forEach
        savedItemQueries.tombstoneSavedItem(now = now, id = item.id)
        // Its tags go with it, as SavedItemsDataRepository.delete does (QA-BUG-0870).
        userShelfQueries.getSavedItemTagsForItem(item.id).executeAsList().forEach { tag ->
            userShelfQueries.removeSavedItemTag(item.id, tag.tag)
            val row = ShelfSyncRow.SavedItemTag(tag.saved_item_id, tag.tag, tag.added_at, tag.updated_at)
            if (accountWide) {
                syncOutboxQueries.enqueue(
                    SyncOutboxEntry.new(
                        entityType = row.entityType,
                        entityId = row.entityId,
                        operation = SyncOutboxEntry.OPERATION_DELETE,
                        payload = buildJsonObject {
                            put("saved_item_id", tag.saved_item_id)
                            put("tag", tag.tag)
                            put("updated_at", nowMillis())
                        }.toString(),
                    ),
                )
            } else {
                syncOutboxQueries.deletePendingMutationsForEntityAnyUser(row.entityType, row.entityId)
            }
        }
        if (accountWide) {
            syncOutboxQueries.enqueue(
                SyncOutboxEntry.new(
                    entityType = SyncOutboxEntry.ENTITY_TYPE_SAVED_ITEM,
                    entityId = item.id,
                    operation = SyncOutboxEntry.OPERATION_DELETE,
                    payload = """{"item_id":"${item.id}"}""",
                    baseRevision = item.remote_revision,
                ),
            )
        } else {
            syncOutboxQueries.deletePendingMutationsForEntityAnyUser(SyncOutboxEntry.ENTITY_TYPE_SAVED_ITEM, item.id)
        }
    }
}

internal fun AppDatabase.upsertDeviceFileRow(file: DeviceFileEntity) {
    deviceFileQueries.upsertDeviceFile(
        library_book_id = file.libraryBookId,
        media_type = file.mediaType,
        file_path = file.filePath.toStoredPath(),
        file_size = file.fileSize,
        content_hash = file.contentHash,
        content_hash_algorithm = file.contentHashAlgorithm,
        origin = file.origin,
        added_at = file.addedAt,
        kind = file.kind,
    )
}

internal fun Library_books.toEntity() = LibraryBookEntity(
    libraryBookId = library_book_id,
    title = title,
    author = author,
    description = description,
    coverPath = cover_path?.toResolvedPath(),
    publicationDate = publication_date,
    sourceContentHash = source_content_hash,
    sourceContentHashAlgorithm = source_content_hash_algorithm,
    addedAt = added_at,
    lastOpenedAt = last_opened_at,
    remoteRevision = remote_revision,
    deletedAt = deleted_at,
    metadataJson = metadata_json,
)

internal fun Device_files.toEntity() = DeviceFileEntity(
    libraryBookId = library_book_id,
    mediaType = media_type,
    filePath = file_path.toResolvedPath(),
    fileSize = file_size,
    contentHash = content_hash,
    contentHashAlgorithm = content_hash_algorithm,
    origin = origin,
    addedAt = added_at,
    kind = kind,
)

/** The write log follows the surviving book; on a clash the newer write is kept. */
internal fun AppDatabase.mergeLinkedCopyWrites(fromId: String, intoId: String) {
    val fromKey = "library:$fromId"
    val intoKey = "library:$intoId"
    val fromWrite = linkedCopyWriteQueries.getWrite(fromKey).executeAsOneOrNull() ?: return
    val intoWrite = linkedCopyWriteQueries.getWrite(intoKey).executeAsOneOrNull()
    if (intoWrite == null || fromWrite.written_at > intoWrite.written_at) {
        linkedCopyWriteQueries.upsertWrite(
            target_key = intoKey,
            target_book_uuid = intoId,
            source_key = fromWrite.source_key,
            source_observed_at = fromWrite.source_observed_at,
            written_at = fromWrite.written_at,
            marker = fromWrite.marker,
            locator_href = fromWrite.locator_href,
            progression = fromWrite.progression,
            total_progression = fromWrite.total_progression,
            audio_ms = fromWrite.audio_ms,
        )
    }
    linkedCopyWriteQueries.deleteWrite(fromKey)
}

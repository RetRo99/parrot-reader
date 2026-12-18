package com.retro99.database.implementation.dao.books

import co.touchlab.kermit.Logger
import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import app.cash.sqldelight.coroutines.mapToOneOrNull
import com.retro99.database.api.books.ExpectedPositionConflict
import com.retro99.database.api.books.PositionRecord
import com.retro99.database.api.sync.SyncOutboxEntry
import com.retro99.database.implementation.DatabaseManager
import com.retro99.database.implementation.Position
import com.retro99.database.implementation.Remote_position
import com.retro99.database.implementation.dao.library.writeForBook
import com.retro99.database.implementation.dao.sync.enqueue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * SQLDelight DAO for books table operations.
 */
internal class BooksSqlDelightDao(
    private val databaseManager: DatabaseManager,
) {
    private val database get() = databaseManager.getDatabase()
    private val bookQueries get() = database.bookQueries
    private val personQueries get() = database.personQueries
    private val seriesQueries get() = database.seriesQueries
    private val tagQueries get() = database.tagQueries
    private val collectionQueries get() = database.collectionQueries
    private val statusQueries get() = database.statusQueries
    private val bookAuthorQueries get() = database.bookAuthorQueries
    private val bookNarratorQueries get() = database.bookNarratorQueries
    private val bookCreatorQueries get() = database.bookCreatorQueries
    private val bookSeriesQueries get() = database.bookSeriesQueries
    private val bookTagQueries get() = database.bookTagQueries
    private val bookCollectionQueries get() = database.bookCollectionQueries
    private val mediaFileQueries get() = database.mediaFileQueries
    private val readaloudQueries get() = database.readaloudQueries
    private val positionQueries get() = database.positionQueries
    private val syncOutboxQueries get() = database.syncOutboxQueries

    // ==================== BOOK OPERATIONS ====================

    suspend fun upsertBook(book: BookSqlDelightEntity) {
        databaseManager.write {
            bookQueries.upsertBook(
                uuid = book.uuid,
                server_id = book.serverId,
                server_type = book.serverType,
                id = book.id,
                title = book.title,
                subtitle = book.subtitle,
                language = book.language,
                publication_date = book.publicationDate,
                description = book.description,
                rating = book.rating?.toDouble(),
                suffix = book.suffix,
                status_uuid = book.statusUuid,
                cover_url = book.coverUrl,
                created_at = book.createdAt,
                updated_at = book.updatedAt,
                isbn = book.isbn,
                asin = book.asin,
                audio_duration_ms = book.audioDurationMs,
                audio_track_durations_ms = encodeTrackDurations(book.audioTrackDurationsMs),
            )
        }
    }

    suspend fun getAllBooks(): List<BookSqlDelightEntity> {
        return databaseManager.read {
            bookQueries.getAllBooks().executeAsList().map { row ->
                BookSqlDelightEntity(
                    uuid = row.uuid,
                    serverId = row.server_id,
                    serverType = row.server_type,
                    id = row.id,
                    title = row.title,
                    subtitle = row.subtitle,
                    language = row.language,
                    publicationDate = row.publication_date,
                    description = row.description,
                    rating = row.rating?.toFloat(),
                    suffix = row.suffix,
                    statusUuid = row.status_uuid,
                    coverUrl = row.cover_url,
                    createdAt = row.created_at,
                    updatedAt = row.updated_at,
                    isbn = row.isbn,
                    asin = row.asin,
                    audioDurationMs = row.audio_duration_ms,
                    audioTrackDurationsMs = decodeTrackDurations(row.audio_track_durations_ms),
                )
            }
        }
    }

    suspend fun getBookByUuid(uuid: String): BookSqlDelightEntity? {
        return databaseManager.read {
            bookQueries.getBookByUuid(uuid).executeAsOneOrNull()?.let { row ->
                BookSqlDelightEntity(
                    uuid = row.uuid,
                    serverId = row.server_id,
                    serverType = row.server_type,
                    id = row.id,
                    title = row.title,
                    subtitle = row.subtitle,
                    language = row.language,
                    publicationDate = row.publication_date,
                    description = row.description,
                    rating = row.rating?.toFloat(),
                    suffix = row.suffix,
                    statusUuid = row.status_uuid,
                    coverUrl = row.cover_url,
                    createdAt = row.created_at,
                    updatedAt = row.updated_at,
                    isbn = row.isbn,
                    asin = row.asin,
                    audioDurationMs = row.audio_duration_ms,
                    audioTrackDurationsMs = decodeTrackDurations(row.audio_track_durations_ms),
                )
            }
        }
    }

    suspend fun getBooksByServer(serverId: String): List<BookSqlDelightEntity> {
        return databaseManager.read {
            bookQueries.getBooksByServer(serverId).executeAsList().map { row ->
                BookSqlDelightEntity(
                    uuid = row.uuid,
                    serverId = row.server_id,
                    serverType = row.server_type,
                    id = row.id,
                    title = row.title,
                    subtitle = row.subtitle,
                    language = row.language,
                    publicationDate = row.publication_date,
                    description = row.description,
                    rating = row.rating?.toFloat(),
                    suffix = row.suffix,
                    statusUuid = row.status_uuid,
                    coverUrl = row.cover_url,
                    createdAt = row.created_at,
                    updatedAt = row.updated_at,
                    isbn = row.isbn,
                    asin = row.asin,
                    audioDurationMs = row.audio_duration_ms,
                    audioTrackDurationsMs = decodeTrackDurations(row.audio_track_durations_ms),
                )
            }
        }
    }

    suspend fun getBookByServerAndUuid(serverId: String, uuid: String): BookSqlDelightEntity? {
        return databaseManager.read {
            bookQueries.getBookByServerAndUuid(serverId, uuid).executeAsOneOrNull()?.let { row ->
                BookSqlDelightEntity(
                    uuid = row.uuid,
                    serverId = row.server_id,
                    serverType = row.server_type,
                    id = row.id,
                    title = row.title,
                    subtitle = row.subtitle,
                    language = row.language,
                    publicationDate = row.publication_date,
                    description = row.description,
                    rating = row.rating?.toFloat(),
                    suffix = row.suffix,
                    statusUuid = row.status_uuid,
                    coverUrl = row.cover_url,
                    createdAt = row.created_at,
                    updatedAt = row.updated_at,
                    isbn = row.isbn,
                    asin = row.asin,
                    audioDurationMs = row.audio_duration_ms,
                    audioTrackDurationsMs = decodeTrackDurations(row.audio_track_durations_ms),
                )
            }
        }
    }

    suspend fun deleteAllBooks() {
        databaseManager.write {
            database.transaction {
                penStrokeQueries.deleteForAllServerBooks()
                copyFingerprintQueries.deleteAll()
                bookQueries.deleteAllBooks()
            }
        }
    }

    suspend fun deleteBook(uuid: String) {
        databaseManager.write {
            bookQueries.deleteBook(uuid)
            copyFingerprintQueries.deleteForCopy(uuid)
            penStrokeQueries.deleteForGoneBook(uuid)
        }
    }

    suspend fun deleteBooksByServer(serverId: String) {
        databaseManager.write {
            database.transaction {
                penStrokeQueries.deleteForServerBooks(serverId)
                copyFingerprintQueries.deleteForServer(serverId)
                bookQueries.deleteBooksByServer(serverId)
            }
        }
    }

    suspend fun getBooksCount(): Long {
        return databaseManager.read {
            bookQueries.getBooksCount().executeAsOne()
        }
    }

    suspend fun getBooksCountByServer(serverId: String): Long {
        return databaseManager.read {
            bookQueries.getBooksCountByServer(serverId).executeAsOne()
        }
    }

    // ==================== PERSON OPERATIONS ====================

    suspend fun upsertPerson(person: PersonSqlDelightEntity) {
        databaseManager.write {
            personQueries.upsertPerson(
                uuid = person.uuid,
                name = person.name,
                file_as = person.fileAs,
                created_at = person.createdAt,
                updated_at = person.updatedAt,
            )
        }
    }

    suspend fun getPersonByUuid(uuid: String): PersonSqlDelightEntity? {
        return databaseManager.read {
            personQueries.getPersonByUuid(uuid).executeAsOneOrNull()?.let { row ->
                PersonSqlDelightEntity(
                    uuid = row.uuid,
                    name = row.name,
                    fileAs = row.file_as,
                    createdAt = row.created_at,
                    updatedAt = row.updated_at,
                )
            }
        }
    }

    suspend fun getAuthorsByBookUuid(bookUuid: String): List<PersonSqlDelightEntity> {
        return databaseManager.read {
            bookAuthorQueries.getAuthorsByBookUuid(bookUuid).executeAsList().map { row ->
                PersonSqlDelightEntity(
                    uuid = row.uuid,
                    name = row.name,
                    fileAs = row.file_as,
                    createdAt = row.created_at,
                    updatedAt = row.updated_at,
                )
            }
        }
    }

    suspend fun getNarratorsByBookUuid(bookUuid: String): List<PersonSqlDelightEntity> {
        return databaseManager.read {
            bookNarratorQueries.getNarratorsByBookUuid(bookUuid).executeAsList().map { row ->
                PersonSqlDelightEntity(
                    uuid = row.uuid,
                    name = row.name,
                    fileAs = row.file_as,
                    createdAt = row.created_at,
                    updatedAt = row.updated_at,
                )
            }
        }
    }

    suspend fun getCreatorsByBookUuid(bookUuid: String): List<PersonSqlDelightEntity> {
        return databaseManager.read {
            bookCreatorQueries.getCreatorsByBookUuid(bookUuid).executeAsList().map { row ->
                PersonSqlDelightEntity(
                    uuid = row.uuid,
                    name = row.name,
                    fileAs = row.file_as,
                    createdAt = row.created_at,
                    updatedAt = row.updated_at,
                )
            }
        }
    }

    suspend fun insertBookAuthor(bookUuid: String, personUuid: String) {
        databaseManager.write {
            bookAuthorQueries.insertBookAuthor(bookUuid, personUuid)
        }
    }

    suspend fun insertBookNarrator(bookUuid: String, personUuid: String) {
        databaseManager.write {
            bookNarratorQueries.insertBookNarrator(bookUuid, personUuid)
        }
    }

    suspend fun insertBookCreator(bookUuid: String, personUuid: String) {
        databaseManager.write {
            bookCreatorQueries.insertBookCreator(bookUuid, personUuid)
        }
    }

    suspend fun deleteBookAuthors(bookUuid: String) {
        databaseManager.write {
            bookAuthorQueries.deleteBookAuthors(bookUuid)
        }
    }

    suspend fun deleteBookNarrators(bookUuid: String) {
        databaseManager.write {
            bookNarratorQueries.deleteBookNarrators(bookUuid)
        }
    }

    suspend fun deleteBookCreators(bookUuid: String) {
        databaseManager.write {
            bookCreatorQueries.deleteBookCreators(bookUuid)
        }
    }

    // ==================== SERIES OPERATIONS ====================

    suspend fun upsertSeries(series: SeriesSqlDelightEntity) {
        databaseManager.write {
            seriesQueries.upsertSeries(
                uuid = series.uuid,
                name = series.name,
                featured = series.featured?.toLong(),
                created_at = series.createdAt,
                updated_at = series.updatedAt,
            )
        }
    }

    suspend fun getSeriesByBookUuid(bookUuid: String): List<BookSeriesSqlDelightEntity> {
        return databaseManager.read {
            bookSeriesQueries.getSeriesByBookUuid(bookUuid).executeAsList().map { row ->
                BookSeriesSqlDelightEntity(
                    bookUuid = bookUuid,
                    seriesUuid = row.uuid,
                    position = row.position,
                )
            }
        }
    }

    suspend fun getSeriesEntityByUuid(uuid: String): SeriesSqlDelightEntity? {
        return databaseManager.read {
            seriesQueries.getSeriesByUuid(uuid).executeAsOneOrNull()?.let { row ->
                SeriesSqlDelightEntity(
                    uuid = row.uuid,
                    name = row.name,
                    featured = row.featured?.toInt(),
                    createdAt = row.created_at,
                    updatedAt = row.updated_at,
                )
            }
        }
    }

    suspend fun insertBookSeries(bookUuid: String, seriesUuid: String, position: Double?) {
        databaseManager.write {
            bookSeriesQueries.insertBookSeries(bookUuid, seriesUuid, position?.toDouble())
        }
    }

    suspend fun deleteBookSeries(bookUuid: String) {
        databaseManager.write {
            bookSeriesQueries.deleteBookSeries(bookUuid)
        }
    }

    suspend fun getAllSeries(): List<SeriesSqlDelightEntity> {
        return databaseManager.read {
            seriesQueries.getAllSeries().executeAsList().map { row ->
                SeriesSqlDelightEntity(
                    uuid = row.uuid,
                    name = row.name,
                    featured = row.featured?.toInt(),
                    createdAt = row.created_at,
                    updatedAt = row.updated_at,
                )
            }
        }
    }

    suspend fun deleteAllSeries() {
        databaseManager.write {
            seriesQueries.deleteAllSeries()
        }
    }

    // ==================== TAG OPERATIONS ====================

    suspend fun upsertTag(tag: TagSqlDelightEntity) {
        databaseManager.write {
            tagQueries.upsertTag(
                uuid = tag.uuid,
                name = tag.name,
                created_at = tag.createdAt,
                updated_at = tag.updatedAt,
            )
        }
    }

    suspend fun getTagsByBookUuid(bookUuid: String): List<TagSqlDelightEntity> {
        return databaseManager.read {
            bookTagQueries.getTagsByBookUuid(bookUuid).executeAsList().map { row ->
                TagSqlDelightEntity(
                    uuid = row.uuid,
                    name = row.name,
                    createdAt = row.created_at,
                    updatedAt = row.updated_at,
                )
            }
        }
    }

    suspend fun insertBookTag(bookUuid: String, tagUuid: String) {
        databaseManager.write {
            bookTagQueries.insertBookTag(bookUuid, tagUuid)
        }
    }

    suspend fun deleteBookTags(bookUuid: String) {
        databaseManager.write {
            bookTagQueries.deleteBookTags(bookUuid)
        }
    }

    // ==================== COLLECTION OPERATIONS ====================

    suspend fun upsertCollection(collection: CollectionSqlDelightEntity) {
        databaseManager.write {
            collectionQueries.upsertCollection(
                uuid = collection.uuid,
                name = collection.name,
                created_at = collection.createdAt,
                updated_at = collection.updatedAt,
            )
        }
    }

    suspend fun getCollectionsByBookUuid(bookUuid: String): List<CollectionSqlDelightEntity> {
        return databaseManager.read {
            bookCollectionQueries.getCollectionsByBookUuid(bookUuid).executeAsList().map { row ->
                CollectionSqlDelightEntity(
                    uuid = row.uuid,
                    name = row.name,
                    createdAt = row.created_at,
                    updatedAt = row.updated_at,
                )
            }
        }
    }

    suspend fun insertBookCollection(bookUuid: String, collectionUuid: String) {
        databaseManager.write {
            bookCollectionQueries.insertBookCollection(bookUuid, collectionUuid)
        }
    }

    suspend fun deleteBookCollections(bookUuid: String) {
        databaseManager.write {
            bookCollectionQueries.deleteBookCollections(bookUuid)
        }
    }

    // ==================== STATUS OPERATIONS ====================

    suspend fun upsertStatus(status: StatusSqlDelightEntity) {
        databaseManager.write {
            statusQueries.upsertStatus(
                uuid = status.uuid,
                name = status.name,
                created_at = status.createdAt,
                updated_at = status.updatedAt,
            )
        }
    }

    suspend fun getStatusByUuid(uuid: String): StatusSqlDelightEntity? {
        return databaseManager.read {
            statusQueries.getStatusByUuid(uuid).executeAsOneOrNull()?.let { row ->
                StatusSqlDelightEntity(
                    uuid = row.uuid,
                    name = row.name,
                    createdAt = row.created_at,
                    updatedAt = row.updated_at,
                )
            }
        }
    }

    // ==================== MEDIA FILE OPERATIONS ====================

    suspend fun upsertMediaFile(mediaFile: MediaFileSqlDelightEntity) {
        databaseManager.write {
            mediaFileQueries.upsertMediaFile(
                uuid = mediaFile.uuid,
                book_uuid = mediaFile.bookUuid,
                type = mediaFile.type,
                filepath = mediaFile.filepath,
                missing = mediaFile.missing?.toLong(),
                size = mediaFile.size,
                created_at = mediaFile.createdAt,
                updated_at = mediaFile.updatedAt,
                kind = mediaFile.kind,
            )
        }
    }

    suspend fun getMediaFilesByBookUuid(bookUuid: String): List<MediaFileSqlDelightEntity> {
        return databaseManager.read {
            mediaFileQueries.getMediaFilesByBookUuid(bookUuid).executeAsList().map { row ->
                MediaFileSqlDelightEntity(
                    uuid = row.uuid,
                    bookUuid = row.book_uuid,
                    type = row.type,
                    filepath = row.filepath,
                    missing = row.missing?.toInt(),
                    size = row.size,
                    createdAt = row.created_at,
                    updatedAt = row.updated_at,
                    kind = row.kind,
                )
            }
        }
    }

    suspend fun deleteMediaFilesByBookUuid(bookUuid: String) {
        databaseManager.write {
            mediaFileQueries.deleteMediaFilesByBookUuid(bookUuid)
        }
    }

    suspend fun deleteMediaFilesByBookUuidExceptTypes(bookUuid: String, keptTypes: Collection<String>) {
        databaseManager.write {
            mediaFileQueries.deleteMediaFilesByBookUuidExceptTypes(bookUuid, keptTypes)
        }
    }

    // ==================== READALOUD OPERATIONS ====================

    suspend fun upsertReadaloud(readaloud: ReadaloudSqlDelightEntity) {
        databaseManager.write {
            readaloudQueries.upsertReadaloud(
                uuid = readaloud.uuid,
                book_uuid = readaloud.bookUuid,
                filepath = readaloud.filepath,
                missing = readaloud.missing?.toLong(),
                status = readaloud.status,
                current_stage = readaloud.currentStage,
                stage_progress = readaloud.stageProgress,
                queue_position = readaloud.queuePosition?.toLong(),
                restart_pending = if (readaloud.restartPending == true) 1L else 0L,
                created_at = readaloud.createdAt,
                updated_at = readaloud.updatedAt,
            )
        }
    }

    suspend fun getReadaloudByBookUuid(bookUuid: String): ReadaloudSqlDelightEntity? {
        return databaseManager.read {
            readaloudQueries.getReadaloudByBookUuid(bookUuid).executeAsOneOrNull()?.let { row ->
                ReadaloudSqlDelightEntity(
                    uuid = row.uuid,
                    bookUuid = row.book_uuid,
                    filepath = row.filepath,
                    missing = row.missing?.toInt(),
                    status = row.status,
                    currentStage = row.current_stage,
                    stageProgress = row.stage_progress,
                    queuePosition = row.queue_position?.toInt(),
                    restartPending = row.restart_pending == 1L,
                    createdAt = row.created_at,
                    updatedAt = row.updated_at,
                )
            }
        }
    }

    suspend fun deleteReadaloudByBookUuid(bookUuid: String) {
        databaseManager.write {
            readaloudQueries.deleteReadaloudByBookUuid(bookUuid)
        }
    }

    // ==================== POSITION OPERATIONS ====================

    suspend fun upsertPosition(position: PositionRecord) {
        databaseManager.write {
            database.writeForBook(position.bookUuid) { insertPosition(position) }
        }
    }

    private fun insertPosition(position: PositionRecord) {
        positionQueries.upsertPosition(
            book_uuid = position.bookUuid,
            library_book_id = position.bookUuid,
            local_generation = position.localGeneration,
            remote_revision = position.remoteRevision,
            timestamp = position.timestamp,
            created_at = position.createdAt,
            updated_at = position.updatedAt,
            locator_href = position.locatorHref,
            locator_type = position.locatorType,
            locator_title = position.locatorTitle,
            locator_target = position.locatorTarget?.toLong(),
            css_selector = position.cssSelector,
            audio_timestamp_ms = position.audioTimestampMs,
            chapter_index = position.chapterIndex?.toLong(),
            progression = position.progression,
            total_chapters = position.totalChapters?.toLong(),
            total_duration_ms = position.totalDurationMs,
            total_progression = position.totalProgression,
            book_time_ms = position.bookTimeMs,
            ebook_location_raw = position.ebookLocationRaw,
            source_device_id = position.sourceDeviceId,
            device_name = position.deviceName,
            position = position.position?.toLong(),
            origin = position.origin,
            observed_at = position.observedAt,
            text_anchor = position.textAnchor,
        )
    }

    suspend fun resolvePositionConflict(
        position: PositionRecord,
        mutation: SyncOutboxEntry?,
        expectedLocalGeneration: Long,
        destinationId: String?,
        expectedPositions: ExpectedPositionConflict?,
    ): Boolean = databaseManager.write {
        database.transactionWithResult {
            val stored = positionQueries.getPositionByBookUuid(position.bookUuid).executeAsOneOrNull()
            if (stored == null || stored.local_generation != expectedLocalGeneration) {
                return@transactionWithResult false
            }
            if (expectedPositions != null) {
                val staged = positionQueries.getRemotePositionByBookUuid(position.bookUuid)
                    .executeAsOneOrNull()?.toPositionEntity()
                if (stored.toPositionEntity() != expectedPositions.local || staged != expectedPositions.remote) {
                    return@transactionWithResult false
                }
            }
            insertPosition(position)
            syncOutboxQueries.deleteSupersededProgress(position.bookUuid, destinationId)
            positionQueries.deleteRemotePosition(position.bookUuid)
            mutation?.let(syncOutboxQueries::enqueue)
            true
        }
    }

    suspend fun upsertPositionWithMutation(
        position: PositionRecord,
        mutation: SyncOutboxEntry,
    ) {
        databaseManager.write {
            // A reader open on a renamed or deleted book (QA-BUG-0556, 1110): see writeForBook.
            database.writeForBook(position.bookUuid) {
                // Two writers can read the same generation before entering this transaction.
                // Allocate it here so a stale conflict response can never match a newer save.
                val stored = positionQueries.getPositionByBookUuid(position.bookUuid).executeAsOneOrNull()
                val generation = maxOf(
                    position.localGeneration,
                    (stored?.local_generation ?: 0L) + 1L,
                )
                insertPosition(position.copy(localGeneration = generation))
                syncOutboxQueries.enqueue(mutation.copy(localGeneration = generation))
            }
        }
    }

    suspend fun applyRemotePositionIfClean(
        position: PositionRecord,
        expectedLocalGeneration: Long?,
        remoteAccountId: String,
        progressEntityIds: Set<String>,
        /** False: only rows queued for [remoteAccountId] itself count, not the unassigned ones another destination will take. */
        countUnassigned: Boolean = true,
    ): Boolean = databaseManager.write {
        database.transactionWithResult {
            val stored = positionQueries.getPositionByBookUuid(position.bookUuid).executeAsOneOrNull()
            if (stored?.local_generation != expectedLocalGeneration) return@transactionWithResult false
            val queued = if (countUnassigned) syncOutboxQueries.getPendingIncludingUnassigned(remoteAccountId)
            else syncOutboxQueries.getPendingMutations(remoteAccountId)
            val dirty = queued.executeAsList().any {
                it.entity_type == SyncOutboxEntry.ENTITY_TYPE_READING_POSITION && it.entity_id in progressEntityIds
            }
            if (dirty) return@transactionWithResult false
            val revision = position.remoteRevision
            if (revision != null) {
                val baseline = positionQueries.getRemotePositionByBookUuid(position.bookUuid).executeAsOneOrNull()
                if (stored?.remote_revision?.let { it > revision } == true || baseline?.remote_revision?.let { it > revision } == true) {
                    return@transactionWithResult false
                }
            }
            insertPosition(position.copy(localGeneration = (stored?.local_generation ?: -1L) + 1L))
            positionQueries.deleteRemotePosition(position.bookUuid)
            true
        }
    }

    suspend fun deleteRemotePositionIfGeneration(
        bookUuid: String,
        expectedLocalGeneration: Long,
        throughRemoteRevision: Long?,
    ): Boolean = databaseManager.write {
        database.transactionWithResult {
            val stored = positionQueries.getPositionByBookUuid(bookUuid).executeAsOneOrNull()
            if (stored?.local_generation != expectedLocalGeneration) return@transactionWithResult false
            if (throughRemoteRevision != null) {
                val baseline = positionQueries.getRemotePositionByBookUuid(bookUuid).executeAsOneOrNull()
                if (baseline?.remote_revision?.let { it > throughRemoteRevision } == true) return@transactionWithResult false
            }
            positionQueries.deleteRemotePosition(bookUuid)
            true
        }
    }

    suspend fun updateRemoteRevision(
        bookUuid: String,
        remoteRevision: Long,
        expectedLocalGeneration: Long?,
    ) {
        databaseManager.write {
            if (expectedLocalGeneration == null) {
                positionQueries.updateRemoteRevision(remoteRevision, bookUuid)
            } else {
                positionQueries.updateRemoteRevisionIfGeneration(
                    remoteRevision,
                    bookUuid,
                    expectedLocalGeneration,
                )
            }
        }
    }

    suspend fun upsertRemotePosition(position: PositionRecord) {
        databaseManager.write {
            database.transaction {
                val revision = position.remoteRevision
                if (revision != null) {
                    val localRevision = positionQueries.getPositionByBookUuid(position.bookUuid).executeAsOneOrNull()?.remote_revision
                    val baselineRevision = positionQueries.getRemotePositionByBookUuid(position.bookUuid).executeAsOneOrNull()?.remote_revision
                    if (localRevision?.let { it > revision } == true || baselineRevision?.let { it > revision } == true) {
                        return@transaction
                    }
                }
                positionQueries.upsertRemotePosition(
                    book_uuid = position.bookUuid,
                    library_book_id = position.libraryBookId,
                    remote_revision = position.remoteRevision,
                    timestamp = position.timestamp,
                    created_at = position.createdAt,
                    updated_at = position.updatedAt,
                    locator_href = position.locatorHref,
                    locator_type = position.locatorType,
                    locator_title = position.locatorTitle,
                    locator_target = position.locatorTarget?.toLong(),
                    css_selector = position.cssSelector,
                    audio_timestamp_ms = position.audioTimestampMs,
                    chapter_index = position.chapterIndex?.toLong(),
                    progression = position.progression,
                    total_chapters = position.totalChapters?.toLong(),
                    total_duration_ms = position.totalDurationMs,
                    total_progression = position.totalProgression,
                    book_time_ms = position.bookTimeMs,
                    ebook_location_raw = position.ebookLocationRaw,
                    source_device_id = position.sourceDeviceId,
                    device_name = position.deviceName,
                    position = position.position?.toLong(),
                )
            }
        }
    }

    suspend fun getRemotePositionByBookUuid(bookUuid: String): PositionRecord? {
        return databaseManager.read {
            positionQueries.getRemotePositionByBookUuid(bookUuid)
                .executeAsOneOrNull()
                ?.toPositionEntity()
        }
    }

    fun observeRemotePositionByBookUuid(bookUuid: String): Flow<PositionRecord?> {
        return databaseManager.observe {
            positionQueries.getRemotePositionByBookUuid(bookUuid).asFlow().mapToOneOrNull(Dispatchers.IO)
        }.map { row -> row?.toPositionEntity() }
    }

    suspend fun deleteRemotePosition(bookUuid: String) {
        databaseManager.write {
            positionQueries.deleteRemotePosition(bookUuid)
        }
    }

    suspend fun getPositionByBookUuid(bookUuid: String): PositionRecord? {
        return databaseManager.read {
            positionQueries.getPositionByBookUuid(bookUuid)
                .executeAsOneOrNull()
                ?.toPositionEntity()
        }
    }

    suspend fun getPositionByLibraryBookId(libraryBookId: String): PositionRecord? {
        return databaseManager.read {
            positionQueries.getPositionByLibraryBookId(libraryBookId)
                .executeAsOneOrNull()
                ?.toPositionEntity()
        }
    }

    suspend fun deletePosition(bookUuid: String) {
        databaseManager.write {
            positionQueries.deletePosition(bookUuid)
        }
    }

    suspend fun getAllPositions(): List<PositionRecord> {
        return databaseManager.read {
            positionQueries.getAllPositions().executeAsList().map { it.toPositionEntity() }
        }
    }

    /**
     * Observes position changes for a specific book.
     * Emits whenever the position for this book is updated in the database.
     */
    fun observePositionByBookUuid(bookUuid: String): Flow<PositionRecord?> {
        return databaseManager.observe {
            positionQueries.getPositionByBookUuid(bookUuid).asFlow().mapToOneOrNull(Dispatchers.IO)
        }
            .map { row -> row?.toPositionEntity() }
    }

    fun observePositionByLibraryBookId(libraryBookId: String): Flow<PositionRecord?> {
        return databaseManager.observe {
            positionQueries.getPositionByLibraryBookId(libraryBookId).asFlow().mapToOneOrNull(Dispatchers.IO)
        }
            .map { row -> row?.toPositionEntity() }
    }

    /**
     * Observes all position changes.
     * Emits whenever any position is updated in the database.
     */
    fun observeAllPositions(): Flow<List<PositionRecord>> {
        return databaseManager.observe { positionQueries.getAllPositions().asFlow().mapToList(Dispatchers.IO) }
            .map { list ->
                list.map { it.toPositionEntity() }
            }
    }

    private fun Position.toPositionEntity(): PositionRecord {
        return PositionRecord(
            bookUuid = book_uuid,
            libraryBookId = library_book_id,
            localGeneration = local_generation,
            remoteRevision = remote_revision,
            timestamp = timestamp,
            createdAt = created_at,
            updatedAt = updated_at,
            locatorHref = locator_href,
            locatorType = locator_type,
            locatorTitle = locator_title,
            locatorTarget = locator_target?.toInt(),
            cssSelector = css_selector,
            audioTimestampMs = audio_timestamp_ms,
            chapterIndex = chapter_index?.toInt(),
            progression = progression,
            totalChapters = total_chapters?.toInt(),
            totalDurationMs = total_duration_ms,
            totalProgression = total_progression,
            bookTimeMs = book_time_ms,
            ebookLocationRaw = ebook_location_raw,
            position = position?.toInt(),
            origin = origin,
            observedAt = observed_at,
            textAnchor = text_anchor,
            sourceDeviceId = source_device_id,
            deviceName = device_name,
        )
    }

    private fun Remote_position.toPositionEntity(): PositionRecord {
        return PositionRecord(
            bookUuid = book_uuid,
            libraryBookId = library_book_id,
            remoteRevision = remote_revision,
            timestamp = timestamp,
            createdAt = created_at,
            updatedAt = updated_at,
            locatorHref = locator_href,
            locatorType = locator_type,
            locatorTitle = locator_title,
            locatorTarget = locator_target?.toInt(),
            cssSelector = css_selector,
            audioTimestampMs = audio_timestamp_ms,
            chapterIndex = chapter_index?.toInt(),
            progression = progression,
            totalChapters = total_chapters?.toInt(),
            totalDurationMs = total_duration_ms,
            totalProgression = total_progression,
            bookTimeMs = book_time_ms,
            ebookLocationRaw = ebook_location_raw,
            position = position?.toInt(),
            sourceDeviceId = source_device_id,
            deviceName = device_name,
        )
    }

    suspend fun deleteAllRelatedData() {
        databaseManager.write {
            database.transaction {
                penStrokeQueries.deleteForAllServerBooks()
                copyFingerprintQueries.deleteAll()
                bookAuthorQueries.deleteAllBookAuthors()
                bookNarratorQueries.deleteAllBookNarrators()
                bookCreatorQueries.deleteAllBookCreators()
                bookSeriesQueries.deleteAllBookSeries()
                bookTagQueries.deleteAllBookTags()
                bookCollectionQueries.deleteAllBookCollections()
                mediaFileQueries.deleteAllMediaFiles()
                readaloudQueries.deleteAllReadalouds()
                positionQueries.deleteAllPositions()
                positionQueries.deleteAllRemotePositions()
                personQueries.deleteAllPersons()
                seriesQueries.deleteAllSeries()
                tagQueries.deleteAllTags()
                collectionQueries.deleteAllCollections()
                statusQueries.deleteAllStatuses()
                bookQueries.deleteAllBooks()
            }
        }
    }
}

package com.retro99.database.implementation.dao.catalogue

import app.cash.sqldelight.coroutines.asFlow
import com.retro99.database.api.catalogue.CatalogueAcquisitionEntity
import com.retro99.database.api.catalogue.CatalogueAcquisitionsDatabase
import com.retro99.database.api.catalogue.CatalogueBookSourceEntity
import com.retro99.database.api.catalogue.CatalogueBookSourcesDatabase
import com.retro99.database.api.catalogue.CatalogueLibraryMatch
import com.retro99.database.api.catalogue.CatalogueDocumentEntity
import com.retro99.database.api.catalogue.CatalogueDocumentKey
import com.retro99.database.api.catalogue.CatalogueDocumentsDatabase
import com.retro99.database.implementation.AppDatabase
import com.retro99.database.implementation.DatabaseAccess
import com.retro99.database.implementation.FixedDatabaseAccess
import com.retro99.database.implementation.Catalogue_acquisitions
import com.retro99.database.implementation.Catalogue_book_sources
import com.retro99.database.implementation.Catalogue_documents
import kotlinx.coroutines.flow.map

/** Reads and writes go through [access], which keeps the profile's database open while they run; [database] is that database inside them. */
internal class CatalogueAcquisitionsSqlDelightDao(
    private val database: () -> AppDatabase,
    private val access: DatabaseAccess,
) : CatalogueAcquisitionsDatabase {
    /** A fixed database, as tests use: reads and writes need not wait. */
    constructor(database: () -> AppDatabase) : this(database, FixedDatabaseAccess(database))

    private val queries get() = database().catalogueAcquisitionQueries

    private suspend fun <T> read(block: AppDatabase.() -> T): T = access.read { block() }
    private suspend fun <T> write(block: () -> T): T = access.write { block() }

    override suspend fun insert(acquisition: CatalogueAcquisitionEntity) = write {
        queries.insertCatalogueAcquisition(
            request_id = acquisition.requestId,
            source_id = acquisition.sourceId,
            publication_key = acquisition.publicationKey,
            detail_identity = acquisition.detailIdentity,
            detail_url = acquisition.detailUrl,
            representation_key = acquisition.representationKey,
            title = acquisition.title,
            author = acquisition.author,
            cover_reference = acquisition.coverReference,
            catalogue_name = acquisition.catalogueName,
            state = acquisition.state,
            queue_position = acquisition.queuePosition,
            staging_path = acquisition.stagingPath,
            expected_size_bytes = acquisition.expectedSizeBytes,
            bytes_so_far = acquisition.bytesSoFar,
            local_hash = acquisition.localHash,
            library_book_id = acquisition.libraryBookId,
            failure_reason = acquisition.failureReason,
            created_at = acquisition.createdAt,
            updated_at = acquisition.updatedAt,
            completed_at = acquisition.completedAt,
            attempts = acquisition.attempts.toLong(),
            rights_text = acquisition.rightsText,
            catalogue_updated = acquisition.catalogueUpdated,
            needed_bytes = acquisition.neededBytes,
        )
        Unit
    }

    override suspend fun update(acquisition: CatalogueAcquisitionEntity) = write {
        queries.updateCatalogueAcquisition(
            detail_url = acquisition.detailUrl,
            state = acquisition.state,
            queue_position = acquisition.queuePosition,
            staging_path = acquisition.stagingPath,
            expected_size_bytes = acquisition.expectedSizeBytes,
            bytes_so_far = acquisition.bytesSoFar,
            local_hash = acquisition.localHash,
            library_book_id = acquisition.libraryBookId,
            failure_reason = acquisition.failureReason,
            updated_at = acquisition.updatedAt,
            completed_at = acquisition.completedAt,
            attempts = acquisition.attempts.toLong(),
            needed_bytes = acquisition.neededBytes,
            request_id = acquisition.requestId,
        )
        Unit
    }

    override suspend fun updateProgress(
        requestId: String,
        bytesSoFar: Long,
        expectedSizeBytes: Long?,
        updatedAt: Long,
    ) = write {
        queries.updateCatalogueAcquisitionProgress(bytesSoFar, expectedSizeBytes, updatedAt, requestId)
        Unit
    }

    override suspend fun get(requestId: String): CatalogueAcquisitionEntity? = read {
        catalogueAcquisitionQueries.getCatalogueAcquisition(requestId).executeAsOneOrNull()?.toEntity()
    }

    override suspend fun findUnfinished(
        sourceId: String,
        publicationKey: String,
        representationKey: String,
    ): CatalogueAcquisitionEntity? = read {
        catalogueAcquisitionQueries.findUnfinishedCatalogueAcquisition(sourceId, publicationKey, representationKey)
            .executeAsOneOrNull()
            ?.toEntity()
    }

    override suspend fun getAll(): List<CatalogueAcquisitionEntity> = read {
        catalogueAcquisitionQueries.getAllCatalogueAcquisitions().executeAsList().map(Catalogue_acquisitions::toEntity)
    }

    override suspend fun observeChanges() = read {
        catalogueAcquisitionQueries.getAllCatalogueAcquisitions().asFlow().map { Unit }
    }

    override suspend fun getBySource(sourceId: String): List<CatalogueAcquisitionEntity> =
        read {
            catalogueAcquisitionQueries.getCatalogueAcquisitionsBySource(sourceId).executeAsList()
                .map(Catalogue_acquisitions::toEntity)
        }

    override suspend fun getByStates(states: List<String>): List<CatalogueAcquisitionEntity> =
        if (states.isEmpty()) emptyList() else read {
            catalogueAcquisitionQueries.getCatalogueAcquisitionsByStates(states).executeAsList()
                .map(Catalogue_acquisitions::toEntity)
        }

    override suspend fun getCompletedSince(sinceMillis: Long): List<CatalogueAcquisitionEntity> =
        read {
            catalogueAcquisitionQueries.getCatalogueAcquisitionsCompletedSince(sinceMillis).executeAsList()
                .map(Catalogue_acquisitions::toEntity)
        }

    override suspend fun nextQueuePosition(): Long = read {
        (catalogueAcquisitionQueries.maxCatalogueAcquisitionQueuePosition().executeAsOne().MAX ?: 0L) + 1L
    }

    override suspend fun delete(requestId: String) = write {
        queries.deleteCatalogueAcquisition(requestId)
        Unit
    }

    override suspend fun deleteCompleted() = write {
        queries.deleteCompletedCatalogueAcquisitions()
        Unit
    }

    override suspend fun deleteCompletedBefore(beforeMillis: Long) = write {
        queries.deleteCatalogueAcquisitionsCompletedBefore(beforeMillis)
        Unit
    }
}

internal class CatalogueBookSourcesSqlDelightDao(
    private val database: () -> AppDatabase,
    private val access: DatabaseAccess,
) : CatalogueBookSourcesDatabase {
    /** A fixed database, as tests use: reads and writes need not wait. */
    constructor(database: () -> AppDatabase) : this(database, FixedDatabaseAccess(database))

    private val queries get() = database().catalogueBookSourceQueries

    private suspend fun <T> read(block: AppDatabase.() -> T): T = access.read { block() }
    private suspend fun <T> write(block: () -> T): T = access.write { block() }

    override suspend fun insert(source: CatalogueBookSourceEntity) = write {
        queries.insertCatalogueBookSource(
            id = source.id,
            library_book_id = source.libraryBookId,
            source_id = source.sourceId,
            catalogue_name = source.catalogueName,
            catalogue_origin = source.catalogueOrigin,
            publication_key = source.publicationKey,
            detail_identity = source.detailIdentity,
            selected_format = source.selectedFormat,
            rights_text = source.rightsText,
            catalogue_updated = source.catalogueUpdated,
            content_hash = source.contentHash,
            acquired_at = source.acquiredAt,
        )
        Unit
    }

    override suspend fun insertIfAbsent(source: CatalogueBookSourceEntity) = write {
        queries.insertCatalogueBookSourceIfAbsent(
            id = source.id,
            library_book_id = source.libraryBookId,
            source_id = source.sourceId,
            catalogue_name = source.catalogueName,
            catalogue_origin = source.catalogueOrigin,
            publication_key = source.publicationKey,
            detail_identity = source.detailIdentity,
            selected_format = source.selectedFormat,
            rights_text = source.rightsText,
            catalogue_updated = source.catalogueUpdated,
            content_hash = source.contentHash,
            acquired_at = source.acquiredAt,
        )
        Unit
    }

    override suspend fun findInLibrary(
        sourceId: String,
        identities: Collection<String>,
    ): List<CatalogueLibraryMatch> = read {
        // Each identity is bound twice; stay well under SQLite's limit on bound values.
        identities.distinct().chunked(MAX_IDENTITIES_PER_QUERY).flatMap { chunk ->
            catalogueBookSourceQueries.findCatalogueBooksInLibrary(sourceId, chunk).executeAsList().map { row ->
                CatalogueLibraryMatch(row.publication_key, row.detail_identity, row.library_book_id, row.acquired_at, row.is_audiobook != 0L)
            }
        }.distinct()
    }

    override suspend fun findLocalEbookBySha256(hash: String): String? = read {
        catalogueBookSourceQueries.findLocalCatalogueEbookBySha256(hash).executeAsOneOrNull()
    }

    override suspend fun getForBook(libraryBookId: String): List<CatalogueBookSourceEntity> =
        read {
            catalogueBookSourceQueries.getCatalogueBookSourcesForBook(libraryBookId).executeAsList()
                .map(Catalogue_book_sources::toEntity)
        }

    override suspend fun getForSource(sourceId: String): List<CatalogueBookSourceEntity> =
        read {
            catalogueBookSourceQueries.getCatalogueBookSourcesForSource(sourceId).executeAsList()
                .map(Catalogue_book_sources::toEntity)
        }

    override suspend fun countBooksForSource(sourceId: String): Long = read {
        catalogueBookSourceQueries.countCatalogueBooksForSource(sourceId).executeAsOne()
    }

}

internal class CatalogueDocumentsSqlDelightDao(
    private val database: () -> AppDatabase,
    private val access: DatabaseAccess,
) : CatalogueDocumentsDatabase {
    /** A fixed database, as tests use: reads and writes need not wait. */
    constructor(database: () -> AppDatabase) : this(database, FixedDatabaseAccess(database))

    private val queries get() = database().catalogueDocumentQueries

    private suspend fun <T> read(block: AppDatabase.() -> T): T = access.read { block() }
    private suspend fun <T> write(block: () -> T): T = access.write { block() }

    override suspend fun upsert(document: CatalogueDocumentEntity) = write {
        queries.upsertCatalogueDocument(
            source_id = document.sourceId,
            access_generation = document.accessGeneration,
            request_url = document.requestUrl,
            content_type = document.contentType,
            etag = document.eTag,
            last_modified = document.lastModified,
            stored_at = document.storedAt,
            payload = document.payload,
            size_bytes = document.sizeBytes,
            effective_url = document.effectiveUrl,
        )
        Unit
    }

    override suspend fun get(
        sourceId: String,
        accessGeneration: Long,
        requestUrl: String,
    ): CatalogueDocumentEntity? = read {
        catalogueDocumentQueries.getCatalogueDocument(sourceId, accessGeneration, requestUrl).executeAsOneOrNull()?.toEntity()
    }

    override suspend fun totalSizeBytes(): Long = read {
        catalogueDocumentQueries.catalogueDocumentsTotalSize().executeAsOne()
    }

    override suspend fun count(): Long = read {
        catalogueDocumentQueries.countCatalogueDocuments().executeAsOne()
    }

    override suspend fun oldestKeys(limit: Long): List<CatalogueDocumentKey> = read {
        catalogueDocumentQueries.getOldestCatalogueDocumentKeys(limit).executeAsList().map { row ->
            CatalogueDocumentKey(row.source_id, row.access_generation, row.request_url, row.size_bytes)
        }
    }

    override suspend fun delete(sourceId: String, accessGeneration: Long, requestUrl: String) =
        write {
            queries.deleteCatalogueDocument(sourceId, accessGeneration, requestUrl)
            Unit
        }

    override suspend fun deleteForSource(sourceId: String) = write {
        queries.deleteCatalogueDocumentsForSource(sourceId)
        Unit
    }

    override suspend fun deleteOtherGenerations(sourceId: String, accessGeneration: Long) =
        write {
            queries.deleteCatalogueDocumentsOfOtherGenerations(sourceId, accessGeneration)
            Unit
        }

}

private const val MAX_IDENTITIES_PER_QUERY = 400

private fun Catalogue_acquisitions.toEntity() = CatalogueAcquisitionEntity(
    requestId = request_id,
    sourceId = source_id,
    publicationKey = publication_key,
    detailIdentity = detail_identity,
    detailUrl = detail_url,
    representationKey = representation_key,
    title = title,
    author = author,
    coverReference = cover_reference,
    catalogueName = catalogue_name,
    state = state,
    queuePosition = queue_position,
    stagingPath = staging_path,
    expectedSizeBytes = expected_size_bytes,
    bytesSoFar = bytes_so_far,
    localHash = local_hash,
    libraryBookId = library_book_id,
    failureReason = failure_reason,
    createdAt = created_at,
    updatedAt = updated_at,
    completedAt = completed_at,
    attempts = attempts.toInt(),
    rightsText = rights_text,
    catalogueUpdated = catalogue_updated,
    neededBytes = needed_bytes,
)

private fun Catalogue_book_sources.toEntity() = CatalogueBookSourceEntity(
    id = id,
    libraryBookId = library_book_id,
    sourceId = source_id,
    catalogueName = catalogue_name,
    catalogueOrigin = catalogue_origin,
    publicationKey = publication_key,
    detailIdentity = detail_identity,
    selectedFormat = selected_format,
    rightsText = rights_text,
    catalogueUpdated = catalogue_updated,
    contentHash = content_hash,
    acquiredAt = acquired_at,
)

private fun Catalogue_documents.toEntity() = CatalogueDocumentEntity(
    sourceId = source_id,
    accessGeneration = access_generation,
    requestUrl = request_url,
    contentType = content_type,
    eTag = etag,
    lastModified = last_modified,
    storedAt = stored_at,
    payload = payload,
    sizeBytes = size_bytes,
    effectiveUrl = effective_url,
)

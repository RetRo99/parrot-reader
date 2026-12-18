package com.retro99.server.implementation.source

import co.touchlab.kermit.Logger
import com.retro99.server.api.SyncJson
import com.retro99.base.result.AppResult
import com.retro99.base.result.CompletableResult
import com.retro99.base.nowMillis
import com.retro99.base.server.LOCAL_SERVER_ID
import com.retro99.database.api.DatabaseExecutor
import com.retro99.database.api.books.PositionDatabase
import com.retro99.database.api.books.PositionEntity
import com.retro99.database.api.library.LibraryBookRedirects
import com.retro99.database.api.library.LibraryBooksDatabase
import com.retro99.database.api.sync.SyncOutboxEntry
import com.retro99.server.api.DropboxReadingPositionMutation
import com.retro99.server.api.LocalReadingPositionMutation
import com.retro99.server.api.PositionOutboxMirror
import com.retro99.server.api.ServerPosition
import com.retro99.server.api.ServerPositionLocalSource
import com.retro99.server.api.SourceDeviceIdentity
import com.retro99.server.api.TextAnchor
import com.retro99.server.api.toPositionEntity
import com.retro99.server.api.toServerPosition
import kotlinx.serialization.encodeToString
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

/**
 * Implementation of ServerPositionLocalSource that uses PositionDatabase for storage.
 * This is shared by all server implementations (Storyteller, Local, etc.).
 */
@Single(binds = [ServerPositionLocalSource::class])
class ServerPositionLocalDataSource(
    @Provided private val positionDatabase: PositionDatabase,
    @Provided private val databaseExecutor: DatabaseExecutor,
    @Provided private val libraryBooksDatabase: LibraryBooksDatabase,
    private val prepareActivityRecorder: PrepareActivityRecorder,
    /** Destinations with a queue of their own (KOReader sync) hear of every save, once it is stored. */
    @Provided private val positionMirrors: List<PositionOutboxMirror>,
) : ServerPositionLocalSource {
    // The Koin compiler leaves out a collection parameter that has a default instead of injecting getAll(): the primary
    // constructor takes the list without one, and this one (tests) has none.
    constructor(
        positionDatabase: PositionDatabase,
        databaseExecutor: DatabaseExecutor,
        libraryBooksDatabase: LibraryBooksDatabase,
        prepareActivityRecorder: PrepareActivityRecorder,
    ) : this(positionDatabase, databaseExecutor, libraryBooksDatabase, prepareActivityRecorder, emptyList())


    override suspend fun getPosition(bookUuid: String): AppResult<ServerPosition?> {
        return databaseExecutor.executeDatabaseOperation {
            positionDatabase.getPositionByBookUuid(bookUuid)?.toServerPosition()
        }
    }

    override suspend fun savePosition(given: ServerPosition): CompletableResult {
        return databaseExecutor.executeDatabaseOperation {
            val position = followRenamedBook(given) ?: return@executeDatabaseOperation
            val storedPosition = positionDatabase.getPositionByBookUuid(position.bookUuid)
            recordReading(storedPosition, position)
            if (position.serverId == LOCAL_SERVER_ID) {
                val localGeneration = (storedPosition?.localGeneration ?: 0L) + 1L
                val libraryPosition = position.keepingOtherPlaceOf(storedPosition).withLibraryBookId()
                positionDatabase.upsertPositionWithMutation(
                    position = libraryPosition.toPositionEntity(
                        remoteRevision = storedPosition?.remoteRevision,
                        localGeneration = localGeneration,
                    ),
                    mutation = libraryPosition.toSyncOutboxEntry(
                        baseRevision = storedPosition?.remoteRevision,
                        localGeneration = localGeneration,
                    ),
                )
            } else {
                positionDatabase.upsertPosition(
                    position.keepingEbookLocationOf(storedPosition)
                        .toPositionEntity(
                            storedPosition?.remoteRevision,
                            localGeneration = (storedPosition?.localGeneration ?: 0L) + 1L,
                        ),
                )
            }
            mirror(position.bookUuid)
        }
    }

    override suspend fun savePositionForBookKey(position: ServerPosition): CompletableResult {
        return databaseExecutor.executeDatabaseOperation {
            val storedPosition = positionDatabase.getPositionByBookUuid(position.bookUuid)
            recordReading(storedPosition, position)
            val localGeneration = (storedPosition?.localGeneration ?: 0L) + 1L
            // A Dropbox book is no library book: its place carries no library book id.
            val place = position.keepingOtherPlaceOf(storedPosition).copy(libraryBookId = null)
            positionDatabase.upsertPositionWithMutation(
                position = place.toPositionEntity(
                    remoteRevision = storedPosition?.remoteRevision,
                    localGeneration = localGeneration,
                ),
                mutation = SyncOutboxEntry.new(
                    entityType = SyncOutboxEntry.ENTITY_TYPE_READING_POSITION,
                    entityId = place.bookUuid,
                    operation = SyncOutboxEntry.OPERATION_UPSERT,
                    payload = mutationJson.encodeToString(
                        DropboxReadingPositionMutation(
                            bookKey = place.bookUuid,
                            position = place,
                            sourceDevice = place.sourceDeviceId?.let { id ->
                                SourceDeviceIdentity(id = id, name = place.deviceName)
                            },
                        ),
                    ),
                    baseRevision = storedPosition?.remoteRevision,
                    localGeneration = localGeneration,
                ),
            )
            mirror(place.bookUuid)
        }
    }

    override suspend fun savePositionWithSync(
        position: ServerPosition,
        remoteAccountId: String,
    ): CompletableResult {
        return databaseExecutor.executeDatabaseOperation {
            require(remoteAccountId.isNotBlank()) { "Remote account ID must not be blank" }

            val storedPosition = positionDatabase.getPositionByBookUuid(position.bookUuid)
            recordReading(storedPosition, position)
            val localGeneration = (storedPosition?.localGeneration ?: 0L) + 1L
            positionDatabase.upsertPositionWithMutation(
                position = position.keepingEbookLocationOf(storedPosition).toPositionEntity(
                    remoteRevision = storedPosition?.remoteRevision,
                    localGeneration = localGeneration,
                ),
                mutation = position.toSyncOutboxEntry(
                    baseRevision = storedPosition?.remoteRevision,
                    localGeneration = localGeneration,
                    cloudUserId = remoteAccountId,
                ),
            )
            mirror(position.bookUuid)
        }
    }

    private suspend fun mirror(bookUuid: String) {
        positionMirrors.forEach { it.positionSaved(bookUuid) }
    }

    private suspend fun recordReading(stored: PositionEntity?, incoming: ServerPosition) {
        val advance = readingAdvance(stored?.toServerPosition(), incoming) ?: return
        val href = incoming.locatorHref ?: return
        prepareActivityRecorder.recordReading(incoming.bookUuid, incoming.serverId, href, advance, nowMillis())
    }

    /**
     * Reading in this app doesn't know Audiobookshelf's `ebookLocation` shape, so a save keeps
     * the stored one: the next push writes that shape back (B4).
     */
    private fun ServerPosition.keepingEbookLocationOf(stored: PositionEntity?): ServerPosition =
        if (ebookLocationRaw != null) this else copy(ebookLocationRaw = stored?.ebookLocationRaw)

    /**
     * One row holds a library book's reading place and its listening place. A save that carries
     * only one of them keeps the other as stored, so listening never moves where Read opens and
     * reading never moves where Listen resumes. A readaloud save carries both and moves both.
     */
    private fun ServerPosition.keepingOtherPlaceOf(stored: PositionEntity?): ServerPosition {
        if (stored == null) return this
        val hasReadingPlace = locatorHref != null
        val hasListeningPlace = audioTimestampMs != null || chapterIndex != null
        return when {
            hasReadingPlace && !hasListeningPlace -> copy(
                audioTimestampMs = stored.audioTimestampMs,
                chapterIndex = stored.chapterIndex,
                bookTimeMs = stored.bookTimeMs,
                totalDurationMs = stored.totalDurationMs,
            )
            hasListeningPlace && !hasReadingPlace && stored.locatorHref != null -> copy(
                locatorHref = stored.locatorHref,
                locatorType = stored.locatorType,
                locatorTitle = stored.locatorTitle,
                locatorTarget = stored.locatorTarget,
                cssSelector = stored.cssSelector,
                progression = stored.progression,
                textAnchor = TextAnchor.fromJson(stored.textAnchor),
                ebookLocationRaw = stored.ebookLocationRaw,
                position = stored.position,
            )
            else -> this
        }
    }

    /**
     * QA-BUG-0556: a reader open on a book's old id saves under the id the book became, so the payload names a live book.
     * Null: the book it became is gone too, and the save is dropped.
     */
    private suspend fun followRenamedBook(position: ServerPosition): ServerPosition? {
        if (position.serverId != LOCAL_SERVER_ID || libraryBooksDatabase.getLibraryBookById(position.bookUuid) != null) return position
        val redirects = LibraryBookRedirects.snapshot()
        val into = redirects.target(position.bookUuid)
        if (into == null) {
            if (!redirects.wasDeleted(position.bookUuid)) return position
            Logger.w { "Dropped a reading position saved for a book the library deleted" }
            return null
        }
        if (libraryBooksDatabase.getLibraryBookById(into) != null) return position.copy(bookUuid = into)
        Logger.w { "Dropped a reading position saved for a book that was renamed and then deleted" }
        return null
    }

    /** I4: the library book id is set only for books in your library. */
    private suspend fun ServerPosition.withLibraryBookId(): ServerPosition = copy(
        libraryBookId = bookUuid.takeIf { id -> libraryBooksDatabase.getLibraryBookById(id) != null },
    )

    override suspend fun getAllPositions(): AppResult<List<ServerPosition>> {
        return databaseExecutor.executeDatabaseOperation {
            positionDatabase.getAllPositions().map { it.toServerPosition() }
        }
    }

    override suspend fun deletePosition(bookUuid: String): CompletableResult {
        return databaseExecutor.executeDatabaseOperation {
            positionDatabase.deletePosition(bookUuid)
        }
    }

    override fun observePosition(bookUuid: String): Flow<ServerPosition?> {
        return positionDatabase.observePositionByBookUuid(bookUuid)
            .map { it?.toServerPosition() }
    }

    override fun observeAllPositions(): Flow<List<ServerPosition>> {
        return positionDatabase.observeAllPositions()
            .map { positions -> positions.map { it.toServerPosition() } }
    }
}

/**
 * This device's place queued again for a destination after the rule kept it (rule 3 in
 * docs/position-ask-backward-spec.md). The reading time stays; the delivery timestamp is fresh,
 * since Storyteller only takes a write newer than the one it holds.
 */
fun PositionEntity.requeuedOutboxEntry(baseRevision: Long?): SyncOutboxEntry =
    toServerPosition().copy(timestamp = nowMillis()).toSyncOutboxEntry(baseRevision, localGeneration)

internal fun ServerPosition.toSyncOutboxEntry(
    baseRevision: Long?,
    localGeneration: Long,
    cloudUserId: String? = null,
): SyncOutboxEntry {
    return SyncOutboxEntry.new(
        entityType = SyncOutboxEntry.ENTITY_TYPE_READING_POSITION,
        entityId = bookUuid,
        operation = SyncOutboxEntry.OPERATION_UPSERT,
        payload = mutationJson.encodeToString(
            LocalReadingPositionMutation(
                bookUuid = bookUuid,
                position = this,
                sourceDevice = sourceDeviceId?.let { id ->
                    SourceDeviceIdentity(id = id, name = deviceName)
                },
            ),
        ),
        baseRevision = baseRevision,
        cloudUserId = cloudUserId,
        localGeneration = localGeneration,
    )
}

private val mutationJson = SyncJson

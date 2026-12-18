package com.retro99.server.parrotcloud

import com.github.michaelbull.result.Err
import com.github.michaelbull.result.Ok
import com.retro99.base.result.AppError
import com.retro99.base.result.AppResult
import com.retro99.base.result.CompletableResult
import com.retro99.base.server.PARROT_CLOUD_SERVER_ID
import com.retro99.database.api.books.PositionDatabase
import com.retro99.database.api.books.PositionEntity
import com.retro99.database.api.sync.SyncOutboxEntry
import com.retro99.server.api.ServerPosition
import com.retro99.server.api.ServerReaderRepository
import com.retro99.server.api.toPositionEntity
import com.retro99.server.api.toServerPosition
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.koin.core.annotation.Provided

/**
 * Positions of books in your library, keyed by the book id. Parrot Cloud lists no books
 * of its own, so this is only reached for ids that are library book ids.
 */
class ParrotCloudReaderRepository(
    override val serverId: String,
    @Provided private val positionDatabase: PositionDatabase,
    private val positionMirrors: List<com.retro99.server.api.PositionOutboxMirror> = emptyList(),
) : ServerReaderRepository {
    private val json = Json {
        encodeDefaults = true
    }

    override suspend fun getPosition(bookUuid: String): AppResult<ServerPosition?> {
        return getLocalPosition(bookUuid)
    }

    override suspend fun saveLocalPositionWithSync(
        bookUuid: String,
        position: ServerPosition,
    ): CompletableResult {
        return try {
            val stored = positionDatabase.getPositionByBookUuid(bookUuid)
            val localGeneration = (stored?.localGeneration ?: 0L) + 1L
            val normalizedPosition = position.copy(
                bookUuid = bookUuid,
                serverId = serverId,
                libraryBookId = bookUuid,
            )
            positionDatabase.upsertPositionWithMutation(
                position = normalizedPosition.toParrotCloudPositionEntity(
                    remoteRevision = stored?.remoteRevision,
                    localGeneration = localGeneration,
                ),
                mutation = SyncOutboxEntry.new(
                    entityType = SyncOutboxEntry.ENTITY_TYPE_READING_POSITION,
                    entityId = bookUuid,
                    operation = SyncOutboxEntry.OPERATION_UPSERT,
                    payload = json.encodeToString(
                        ParrotCloudReadingPositionPayload(
                            libraryBookId = bookUuid,
                            position = normalizedPosition,
                            sourceDevice = normalizedPosition.toCloudSourceDevice(),
                        ),
                    ),
                    baseRevision = stored?.remoteRevision,
                    localGeneration = localGeneration,
                ),
            )
            positionMirrors.forEach { it.positionSaved(bookUuid) }
            Ok(Unit)
        } catch (exception: Exception) {
            Err(AppError.UnknownError(exception))
        }
    }

    override suspend fun getLocalPosition(bookUuid: String): AppResult<ServerPosition?> {
        return try {
            Ok(positionDatabase.getPositionByBookUuid(bookUuid)?.toCloudServerPosition(bookUuid))
        } catch (exception: Exception) {
            Err(AppError.UnknownError(exception))
        }
    }

    override suspend fun saveLocalPosition(position: ServerPosition): CompletableResult {
        return try {
            positionDatabase.upsertPosition(position.toParrotCloudPositionEntity(null))
            Ok(Unit)
        } catch (exception: Exception) {
            Err(AppError.UnknownError(exception))
        }
    }

    override suspend fun getRemotePosition(bookUuid: String): AppResult<ServerPosition?> {
        return try {
            val remotePosition = positionDatabase.getRemotePositionByBookUuid(bookUuid)
            Ok(remotePosition?.toCloudServerPosition(bookUuid))
        } catch (exception: Exception) {
            Err(AppError.UnknownError(exception))
        }
    }
}

/** The stored and pulled `reading_position` payload. */
@Serializable
internal data class ParrotCloudReadingPositionPayload(
    @kotlinx.serialization.SerialName("library_book_id")
    val libraryBookId: String,
    val position: ServerPosition,
    @kotlinx.serialization.SerialName("source_device")
    val sourceDevice: ParrotCloudSourceDevice? = null,
)

@Serializable
internal data class ParrotCloudSourceDevice(
    val id: String,
    val name: String? = null,
)

internal fun ServerPosition.toCloudSourceDevice(): ParrotCloudSourceDevice? =
    sourceDeviceId?.let { id -> ParrotCloudSourceDevice(id = id, name = deviceName) }

// Parrot Cloud keeps no Audiobookshelf `ebookLocation`, so its positions leave it out.
internal fun PositionEntity.toCloudServerPosition(bookUuid: String): ServerPosition =
    toServerPosition(PARROT_CLOUD_SERVER_ID, bookUuid).copy(ebookLocationRaw = null)

internal fun ServerPosition.toParrotCloudPositionEntity(
    remoteRevision: Long?,
    localGeneration: Long = 0L,
): PositionEntity = toPositionEntity(remoteRevision, localGeneration).copy(ebookLocationRaw = null)

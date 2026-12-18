package com.retro99.server.dropbox

import com.github.michaelbull.result.Err
import com.github.michaelbull.result.Ok
import com.github.michaelbull.result.map
import com.retro99.base.result.AppError
import com.retro99.base.result.AppResult
import com.retro99.base.result.CompletableResult
import com.retro99.database.api.books.PositionDatabase
import com.retro99.server.api.ServerPosition
import com.retro99.server.api.ServerPositionLocalSource
import com.retro99.server.api.ServerReaderRepository
import com.retro99.server.api.toServerPosition

/**
 * Reading places of Dropbox books. A save is queued for Parrot Cloud (unassigned, like a library
 * book's) in the same transaction as the place, so it follows the person to their other devices
 * once they have Parrot Cloud, and never leaves this device otherwise.
 */
class DropboxReaderRepository(
    override val serverId: String,
    private val localSource: ServerPositionLocalSource,
    private val positionDatabase: PositionDatabase,
) : ServerReaderRepository {
    override suspend fun getPosition(bookUuid: String): AppResult<ServerPosition?> = getLocalPosition(bookUuid)

    override suspend fun getLocalPosition(bookUuid: String): AppResult<ServerPosition?> =
        // The database keeps no server id: say it.
        localSource.getPosition(bookUuid).map { position -> position?.copy(serverId = serverId) }

    /** A place taken from another device: stored, never queued again. */
    override suspend fun saveLocalPosition(position: ServerPosition): CompletableResult =
        localSource.savePosition(position)

    override suspend fun saveLocalPositionWithSync(bookUuid: String, position: ServerPosition): CompletableResult =
        localSource.savePositionForBookKey(position.copy(bookUuid = bookUuid, serverId = serverId))

    override suspend fun getRemotePosition(bookUuid: String): AppResult<ServerPosition?> =
        try {
            Ok(positionDatabase.getRemotePositionByBookUuid(bookUuid)?.toServerPosition(bookUuid = bookUuid, serverId = serverId))
        } catch (exception: Exception) {
            Err(AppError.UnknownError(exception))
        }
}

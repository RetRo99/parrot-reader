package com.retro99.server.audiobookshelf

import com.github.michaelbull.result.Err
import com.github.michaelbull.result.Ok
import com.github.michaelbull.result.getOrElse
import com.github.michaelbull.result.map
import com.retro99.base.repository.BaseRepository
import com.retro99.base.result.AppResult
import com.retro99.base.result.CompletableResult
import com.retro99.server.api.ServerNetworkClient
import com.retro99.server.api.ServerPosition
import com.retro99.server.api.ServerPositionLocalSource
import com.retro99.server.api.ServerReaderRepository
import com.retro99.server.audiobookshelf.model.AudiobookshelfMeApiModel
import com.retro99.server.audiobookshelf.model.AudiobookshelfMediaProgressApiModel
import com.retro99.server.audiobookshelf.model.toServerPosition
import retro99.network.api.get

/**
 * @param readingOrderHrefs a book's EPUB reading order when it's on this device, or null.
 * @param trackDurationsMs each audio file's length cached for a library item, or null.
 */
class AudiobookshelfReaderRepository(
    private val networkClient: ServerNetworkClient,
    private val localSource: ServerPositionLocalSource,
    private val readingOrderHrefs: suspend (bookUuid: String) -> List<String>? = { _ -> null },
    private val trackDurationsMs: suspend (bookUuid: String) -> List<Long>? = { _ -> null },
) : ServerReaderRepository, BaseRepository {

    override val serverId: String = networkClient.serverId

    override suspend fun getPosition(bookUuid: String): AppResult<ServerPosition?> {
        return remoteWithCacheFallback(
            remoteSource = { getRemotePosition(bookUuid) },
            cacheSource = { getLocalPosition(bookUuid) },
            saveToCache = { position -> localSource.savePosition(position) },
        )
    }

    override suspend fun saveLocalPositionWithSync(
        bookUuid: String,
        position: ServerPosition,
    ): CompletableResult {
        return localSource.savePositionWithSync(
            position = position.copy(
                bookUuid = bookUuid,
                serverId = serverId,
            ),
            remoteAccountId = serverId,
        )
    }

    override suspend fun getLocalPosition(bookUuid: String): AppResult<ServerPosition?> {
        return localSource.getPosition(bookUuid).map { position ->
            position?.copy(serverId = serverId)
        }
    }

    override suspend fun saveLocalPosition(position: ServerPosition): CompletableResult {
        return localSource.savePosition(position)
    }

    override suspend fun getRemotePosition(bookUuid: String): AppResult<ServerPosition?> {
        val apiModel = networkClient.get<AudiobookshelfMediaProgressApiModel?>(
            path = "/api/me/progress/$bookUuid",
        ).getOrElse { error -> return Err(error) }
        return Ok(
            apiModel?.toServerPosition(
                bookUuid = bookUuid,
                serverId = serverId,
                trackDurationsMs = trackDurationsMs(bookUuid),
                readingOrderHrefs = { readingOrderHrefs(bookUuid) },
            ),
        )
    }

    /** Every place the user has, in one request (`GET /api/me`), instead of one request per book. */
    override suspend fun getRemotePositions(bookUuids: Collection<String>): Map<String, ServerPosition?> {
        if (bookUuids.size < 2) return super.getRemotePositions(bookUuids)
        val me = networkClient.get<AudiobookshelfMeApiModel>(path = "/api/me").getOrElse { return emptyMap() }
        val byItem = me.mediaProgress.filter { model -> model.episodeId == null }.associateBy { model -> model.libraryItemId }
        return bookUuids.associateWith { uuid ->
            byItem[uuid]?.toServerPosition(
                bookUuid = uuid,
                serverId = serverId,
                trackDurationsMs = trackDurationsMs(uuid),
                readingOrderHrefs = { readingOrderHrefs(uuid) },
            )
        }
    }
}

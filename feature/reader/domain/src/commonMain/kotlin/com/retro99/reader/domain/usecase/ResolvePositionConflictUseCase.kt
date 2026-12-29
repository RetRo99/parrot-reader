package com.retro99.reader.domain.usecase

import com.github.michaelbull.result.Err
import com.github.michaelbull.result.Ok
import com.retro99.base.result.AppError
import com.retro99.base.result.CompletableResult
import com.retro99.base.server.LOCAL_SERVER_ID
import com.retro99.base.server.PARROT_CLOUD_SERVER_ID
import com.retro99.database.api.books.ExpectedPositionConflict
import com.retro99.database.api.books.PositionDatabase
import com.retro99.database.api.books.PositionEntity
import com.retro99.database.api.books.toPositionRecord
import com.retro99.database.api.sync.SyncOutboxEntry
import com.retro99.reader.domain.model.ReadingProgressResult
import com.retro99.reader.domain.model.isSameReadingPlaceAs
import com.retro99.reader.domain.model.toPositionDomainModel
import com.retro99.reader.domain.model.toServerPosition
import com.retro99.server.api.DropboxReadingPositionMutation
import com.retro99.server.api.InstallationDeviceIdentity
import com.retro99.server.api.isBookKey
import com.retro99.server.api.PositionOrigin
import com.retro99.server.api.PositionOutboxMirror
import com.retro99.server.api.ServerRegistry
import com.retro99.server.api.ServerType
import com.retro99.server.api.ServerPosition
import com.retro99.server.api.SourceDeviceIdentity
import com.retro99.server.api.toPositionEntity
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.koin.core.annotation.Factory
import org.koin.core.annotation.Provided
import kotlin.time.Clock
import co.touchlab.kermit.Logger
import com.retro99.reader.domain.model.PositionDomainModel

/** Both dialogs settle the exact candidates they displayed, without another network fetch. */
@Factory
class ResolvePositionConflictUseCase(
    @Provided private val positionDatabase: PositionDatabase,
    @Provided private val installationDeviceIdentity: InstallationDeviceIdentity,
    @Provided private val choices: PositionChoiceStore,
    @Provided private val serverRegistry: ServerRegistry,
    /** The chosen place is the person's own reading: destinations with a queue of their own (KOReader sync) hear of it. */
    @Provided private val positionMirrors: List<PositionOutboxMirror>,
) {
    // The Koin compiler leaves out a collection parameter that has a default instead of injecting getAll().
    constructor(
        positionDatabase: PositionDatabase,
        installationDeviceIdentity: InstallationDeviceIdentity,
        choices: PositionChoiceStore,
        serverRegistry: ServerRegistry,
    ) : this(positionDatabase, installationDeviceIdentity, choices, serverRegistry, emptyList())

    suspend fun useLocal(conflict: ReadingProgressResult.Conflict): CompletableResult =
        resolve(conflict, useLocal = true)

    /**
     * [live] is the server's place fetched just now ([GetReadingProgressWithConflictUseCase.liveRemote]). The dialog showed the
     * cached baseline; when the server has moved on since, the choice applies the server's current place, so the next pull
     * cannot replace it with the one the person did not pick.
     */
    suspend fun useRemote(conflict: ReadingProgressResult.Conflict, live: PositionDomainModel? = null): CompletableResult =
        resolve(conflict, useLocal = false, live = live)

    private suspend fun resolve(
        conflict: ReadingProgressResult.Conflict,
        useLocal: Boolean,
        live: PositionDomainModel? = null,
    ): CompletableResult {
        val local = conflict.localPosition
        val shown = conflict.remotePosition
        val remote = live?.takeIf { !useLocal && it.bookUuid == shown.bookUuid && !it.isSameReadingPlaceAs(shown) }
            ?.copy(serverId = shown.serverId, origin = PositionOrigin.Remote) ?: shown
        Logger.d(tag = "BookOpenSync") { "Position conflict choice: useLocal=$useLocal, live differs from shown=${remote !== shown}" }
        if (local.bookUuid != shown.bookUuid || local.serverId != shown.serverId) {
            return Err(AppError.NotFoundError("Conflict candidates belong to different copies"))
        }
        return try {
            val stored = positionDatabase.getPositionByBookUuid(local.bookUuid)
                ?: return Err(AppError.NotFoundError("No local position found"))
            val shownRevision = shown.remoteRevision
            if (shownRevision != null && stored.remoteRevision?.let { it > shownRevision } == true) return changedPosition()
            // A quiet notice can rebase ordinary saves, but never a different place that just synced.
            if (stored.origin == PositionEntity.ORIGIN_REMOTE) {
                val current = stored.toPositionDomainModel(local.serverId)
                if (!current.isSameReadingPlaceAs(local) && !current.isSameReadingPlaceAs(shown)) return changedPosition()
            }
            val staged = positionDatabase.getRemotePositionByBookUuid(local.bookUuid)
            if (staged != null) {
                val current = staged.toPositionDomainModel(shown.serverId)
                if (!current.isSameReadingPlaceAs(shown) || current.timestamp != shown.timestamp ||
                    current.remoteRevision != shown.remoteRevision
                ) return changedPosition()
            }
            val now = Clock.System.now()
            // A Dropbox book (no library book id, a book key for an id) queues for Parrot Cloud like a
            // library book: unassigned, in the Dropbox payload shape. Its server id names no sync account.
            val dropboxBook = stored.libraryBookId == null && local.bookUuid.isBookKey() &&
                serverRegistry.getServer(local.serverId)?.type == ServerType.Dropbox
            val destination = local.serverId.takeUnless {
                dropboxBook || it == LOCAL_SERVER_ID || it == PARROT_CLOUD_SERVER_ID
            }
            val selected = if (useLocal) local else remote
            // A choice is not new reading. Keep its observation time and provenance; only
            // the delivery timestamp is refreshed for Storyteller's conditional write.
            val serverPosition = selected.toServerPosition().copy(
                timestamp = if (useLocal) now.toEpochMilliseconds() else selected.timestamp,
                remoteRevision = (if (remote !== shown) remote.remoteRevision else null) ?: shownRevision ?: stored.remoteRevision,
                libraryBookId = stored.libraryBookId,
                origin = if (!useLocal) PositionOrigin.Remote
                    else if (selected.origin == PositionOrigin.LinkedCopy) PositionOrigin.Manual
                    else selected.origin,
            )
            val generation = local.localGeneration + 1L
            val mutation = if (useLocal) SyncOutboxEntry.new(
                entityType = SyncOutboxEntry.ENTITY_TYPE_READING_POSITION,
                entityId = local.bookUuid,
                operation = SyncOutboxEntry.OPERATION_UPSERT,
                payload = if (dropboxBook) json.encodeToString(
                    DropboxReadingPositionMutation(
                        bookKey = local.bookUuid,
                        position = serverPosition,
                        sourceDevice = selected.sourceDeviceId?.let {
                            SourceDeviceIdentity(it, selected.deviceName)
                        } ?: installationDeviceIdentity.getOrCreate(),
                        dismissedRemotePosition = remote.toServerPosition(),
                    ),
                ) else json.encodeToString(
                    ConflictPositionPayload(
                        bookUuid = local.bookUuid,
                        position = serverPosition,
                        dismissedRemotePosition = remote.toServerPosition(),
                        sourceDevice = selected.sourceDeviceId?.let {
                            SourceDeviceIdentity(it, selected.deviceName)
                        } ?: installationDeviceIdentity.getOrCreate(),
                    ),
                ),
                baseRevision = serverPosition.remoteRevision,
                localGeneration = generation,
                cloudUserId = destination,
            ) else null
            val applied = positionDatabase.resolvePositionConflict(
                position = serverPosition.toPositionEntity(serverPosition.remoteRevision, generation),
                mutation = mutation,
                expectedLocalGeneration = local.localGeneration,
                destinationId = destination,
                expectedPositions = ExpectedPositionConflict(stored.toPositionRecord(), staged?.toPositionRecord()),
            )
            if (!applied) return changedPosition()
            choices.remember(local.serverId, local.bookUuid, local, shown)
            if (useLocal) positionMirrors.forEach { it.positionSaved(local.bookUuid) }
            Ok(Unit)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (exception: Exception) {
            Err(AppError.UnknownError(exception))
        }
    }

    private fun changedPosition(): CompletableResult =
        Err(AppError.NotFoundError("Reading position changed while choosing; reopen the conflict"))

    private val json = Json { encodeDefaults = true }
}

/** Same durable payload as ordinary local reading; each destination already decodes it. */
@Serializable
private data class ConflictPositionPayload(
    val bookUuid: String,
    val position: ServerPosition,
    val sourceDevice: SourceDeviceIdentity?,
    val dismissedRemotePosition: ServerPosition,
)

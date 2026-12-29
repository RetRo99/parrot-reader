package com.retro99.reader.domain.usecase

import com.github.michaelbull.result.Ok
import com.github.michaelbull.result.getOrElse
import com.retro99.base.result.AppResult
import com.retro99.database.api.books.PositionDatabase
import com.retro99.database.api.sync.SyncOutboxDatabase
import com.retro99.database.api.sync.SyncOutboxEntry
import com.retro99.reader.domain.model.ConflictDecision
import com.retro99.reader.domain.model.PositionDomainModel
import com.retro99.reader.domain.model.ReadingProgressResult
import com.retro99.reader.domain.model.conflictDecision
import com.retro99.reader.domain.model.toPositionDomainModel
import com.retro99.reader.domain.model.isSameReadingPlaceAs
import com.retro99.server.api.AuthenticatedRepositoryProvider
import com.retro99.server.api.PositionOrigin
import com.retro99.server.api.ServerPosition
import com.retro99.sync.domain.ProgressAccountResolver
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import co.touchlab.kermit.Logger
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import com.retro99.database.api.sync.dropAgreedProgressConflicts
import org.koin.core.annotation.Factory
import org.koin.core.annotation.Provided

/**
 * Use case for getting reading progress with conflict detection.
 *
 * This use case fetches both local and remote positions and detects
 * if there's a conflict that requires user intervention.
 *
 * Follows the Books pattern: uses AuthenticatedRepositoryProvider directly
 * to get ServerReaderRepository, which owns both local and remote position data.
 */
@Factory
class GetReadingProgressWithConflictUseCase(
    @Provided private val repositoryProvider: AuthenticatedRepositoryProvider,
    @Provided private val positionDatabase: PositionDatabase,
    @Provided private val syncOutboxDatabase: SyncOutboxDatabase,
    @Provided private val progressAccountResolver: ProgressAccountResolver,
    @Provided private val choices: PositionChoiceStore,
) {
    /** Use the saved place and any reconciled baseline already on this device. */
    suspend fun downloaded(serverId: String, bookUuid: String): AppResult<ReadingProgressResult> =
        readProgress(serverId, bookUuid, allowRemoteFetch = false)

    /**
     * Gets the reading progress for a book with conflict detection.
     *
     * @param serverId The ID of the server the book belongs to
     * @param bookUuid The UUID of the book
     * @return [ReadingProgressResult.Resolved] if no conflict or positions are the same,
     *         [ReadingProgressResult.Conflict] if user needs to choose between positions
     */
    suspend operator fun invoke(serverId: String, bookUuid: String): AppResult<ReadingProgressResult> =
        readProgress(serverId, bookUuid, allowRemoteFetch = true)

    /** The server's place right now, for a choice of "the server's": null when it cannot be reached in time. */
    suspend fun liveRemote(serverId: String, bookUuid: String): PositionDomainModel? =
        withTimeoutOrNull(FIRST_OPEN_SERVER_WAIT_MS) {
            repositoryProvider.getReaderRepository(serverId)?.getRemotePosition(bookUuid)?.getOrElse { null }?.toPositionDomainModel()
                ?.copy(origin = PositionOrigin.Remote)
        }

    private suspend fun readProgress(serverId: String, bookUuid: String, allowRemoteFetch: Boolean): AppResult<ReadingProgressResult> {
        val serverRepository = repositoryProvider.getReaderRepository(serverId)
            ?: return Ok(ReadingProgressResult.Resolved(null)) // Server not found

        return coroutineScope {
            val localDeferred = async {
                serverRepository.getLocalPosition(bookUuid)
            }
            val remoteDeferred = async {
                val reconciledBaseline = positionDatabase.getRemotePositionByBookUuid(bookUuid)
                if (reconciledBaseline != null) {
                    reconciledBaseline.toPositionDomainModel(serverId).copy(origin = PositionOrigin.Remote)
                } else if (allowRemoteFetch) {
                    // Compatibility fallback for books opened before the shared
                    // refresh has populated a durable remote baseline.
                    serverRepository.getRemotePosition(bookUuid).getOrElse { null }?.toPositionDomainModel()
                } else null
            }

            val localPosition = localDeferred.await().getOrElse { null }?.toPositionDomainModel()
            var remotePosition = remoteDeferred.await()
            if (remotePosition == null && localPosition == null && !allowRemoteFetch) {
                // A first open of a downloaded book has nothing here to start from: wait a moment for the server's place rather
                // than open at the cover (and save it over the server's on close). Slow or failed: the late arrival may still move it.
                remotePosition = withTimeoutOrNull(FIRST_OPEN_SERVER_WAIT_MS) {
                    serverRepository.getRemotePosition(bookUuid).getOrElse { null }?.toPositionDomainModel()
                }
                Logger.d(tag = "BookOpenSync") {
                    "First open with no place here: server place " + if (remotePosition == null) "not available in time" else "found, opening there"
                }
            }

            // Same place on both sides is not a conflict, whatever row is left from before.
            // Rows are found by book alone: the account lookup misses some serverIds. Rows still
            // outstanding follow the same rule as everything else (no forced question).
            dropAgreedProgressConflicts(
                syncOutboxDatabase, positionDatabase, syncOutboxDatabase.getPreservedProgressConflicts(bookUuid),
            )

            // A local choice is durable even before delivery. Only suppress the exact
            // server candidate it rejected; new remote reading must still be offered.
            if (localPosition != null && remotePosition != null &&
                hasDismissedRemote(serverId, bookUuid, remotePosition, localPosition)
            ) {
                return@coroutineScope Ok(ReadingProgressResult.Resolved(localPosition))
            }
            val result = resolvePositionConflict(localPosition, remotePosition)
            settlePreservedConflicts(bookUuid, result)
            Ok(result)
        }
    }

    /**
     * A pair the rule settles leaves nothing waiting (docs/position-ask-backward-spec.md): moved past, the
     * kept rows are dropped (the reader moves and saves); kept, this device's place is sent again. The
     * result still carries both places for the bar.
     */
    @OptIn(kotlin.uuid.ExperimentalUuidApi::class)
    private suspend fun settlePreservedConflicts(bookUuid: String, result: ReadingProgressResult) {
        val conflict = result as? ReadingProgressResult.Conflict ?: return
        val decision = conflict.decision
        if (decision !is ConflictDecision.MoveToOther && decision !is ConflictDecision.KeepThis) return
        syncOutboxDatabase.getPreservedProgressConflicts(bookUuid).forEach { entry ->
            syncOutboxDatabase.delete(entry.mutationId)
            if (decision is ConflictDecision.KeepThis && entry.localGeneration == conflict.localPosition.localGeneration) {
                // A new id: the server replays its stored answer to the old one.
                syncOutboxDatabase.enqueue(
                    entry.copy(
                        mutationId = kotlin.uuid.Uuid.random().toString(),
                        state = SyncOutboxEntry.STATE_PENDING,
                        baseRevision = conflict.remotePosition.remoteRevision ?: entry.baseRevision,
                        attemptCount = 0,
                        nextAttemptAt = null,
                        lastError = null,
                    ),
                )
            }
        }
    }

    internal suspend fun hasDismissedRemote(
        serverId: String,
        bookUuid: String,
        remote: PositionDomainModel,
        local: PositionDomainModel? = null,
    ): Boolean = (local != null && choices.isRemembered(serverId, bookUuid, local, remote)) || syncOutboxDatabase.getPendingIncludingUnassigned(
        progressAccountResolver.accountId(serverId) ?: "",
    ).any { entry ->
        if (entry.entityType != SyncOutboxEntry.ENTITY_TYPE_READING_POSITION ||
            entry.entityId != bookUuid || entry.state == SyncOutboxEntry.STATE_CONFLICT_PRESERVED
        ) return@any false
        val dismissed = runCatching {
            val value = json.parseToJsonElement(entry.payload).jsonObject["dismissedRemotePosition"]
                ?: return@any false
            json.decodeFromJsonElement(ServerPosition.serializer(), value).toPositionDomainModel()
        }.getOrNull() ?: return@any false
        dismissed.serverId == serverId && dismissed.isSameReadingPlaceAs(remote) && dismissed.timestamp == remote.timestamp &&
            dismissed.remoteRevision == remote.remoteRevision
    }

    /**
     * Whether the library and book details show [remote] as another device's place next to [local].
     * Not when the person turned it down, when it is the same place (this device's own upload read
     * back), or when it is older and behind this device's reading that is still waiting to be sent:
     * that is the server before our upload lands. Audiobookshelf keeps no device id to tell these apart.
     */
    internal suspend fun isOtherDevicePlace(
        serverId: String,
        bookUuid: String,
        local: ServerPosition?,
        remote: ServerPosition,
    ): Boolean {
        val remoteModel = remote.toPositionDomainModel()
        if (hasDismissedRemote(serverId, bookUuid, remoteModel, local?.toPositionDomainModel())) return false
        if (local?.totalProgression == null) return true
        return when (conflictDecision(local.toPositionDomainModel(), remoteModel)) {
            ConflictDecision.Silence -> false
            is ConflictDecision.KeepThis -> !hasUnsentProgress(serverId, bookUuid)
            else -> true
        }
    }

    private suspend fun hasUnsentProgress(serverId: String, bookUuid: String): Boolean =
        syncOutboxDatabase.getPendingIncludingUnassigned(progressAccountResolver.accountId(serverId) ?: "").any { entry ->
            entry.entityType == SyncOutboxEntry.ENTITY_TYPE_READING_POSITION && entry.entityId == bookUuid &&
                entry.state != SyncOutboxEntry.STATE_CONFLICT_PRESERVED
        }

    private val json = Json { ignoreUnknownKeys = true }

    /**
     * Resolves positions after shared reconciliation has applied clean remote
     * state or preserved a dirty remote baseline.
     */
    private fun resolvePositionConflict(
        localPosition: PositionDomainModel?,
        remotePosition: PositionDomainModel?,
    ): ReadingProgressResult {
        return when {
            // Both null - no position exists
            localPosition == null && remotePosition == null -> {
                ReadingProgressResult.Resolved(null)
            }
            // Only remote exists
            localPosition == null -> {
                ReadingProgressResult.Resolved(remotePosition)
            }
            // Only local exists
            remotePosition == null -> {
                ReadingProgressResult.Resolved(localPosition)
            }
            // Both exist - preserve both candidates when their semantic
            // positions differ. The decision only weighs newer/further and
            // triggers the dialog when the answer is not obvious.
            !localPosition.isSameReadingPlaceAs(remotePosition) -> {
                ReadingProgressResult.Conflict(
                    localPosition = localPosition,
                    remotePosition = remotePosition,
                    decision = conflictDecision(localPosition, remotePosition),
                )
            }
            // Same semantic position - reconcile metadata without prompting.
            else -> {
                ReadingProgressResult.Resolved(localPosition)
            }
        }
    }
}

private const val FIRST_OPEN_SERVER_WAIT_MS = 2_000L

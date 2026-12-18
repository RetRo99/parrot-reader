package com.retro99.sync.data

import com.retro99.database.api.books.PositionDatabase
import com.retro99.database.api.books.PositionEntity
import com.retro99.database.api.books.PositionRecord
import com.retro99.database.api.books.PositionRule
import com.retro99.database.api.books.isAhead
import com.retro99.database.api.books.ReadingPlace
import com.retro99.database.api.books.SyncedReadingDatabase
import com.retro99.database.api.books.positionRule
import com.retro99.database.api.books.readingPlace
import com.retro99.database.api.links.LinkedCopyWritesDatabase
import com.retro99.database.api.sync.SyncOutboxDatabase
import com.retro99.database.api.sync.SyncOutboxEntry
import com.retro99.sync.domain.EchoClassifier
import com.retro99.sync.domain.ObservedTime
import com.retro99.sync.domain.OwnWrite
import com.retro99.sync.domain.ProgressMutation
import com.retro99.sync.domain.ProgressPushResult
import com.retro99.sync.domain.ProgressSyncTransport
import com.retro99.sync.domain.RemoteProgressSnapshot
import kotlinx.coroutines.CancellationException
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.seconds

/**
 * Shared progress delivery and reconciliation primitive.
 *
 * This class deliberately knows nothing about HTTP, Supabase, or a concrete
 * server payload. A destination supplies the codec that turns its durable
 * outbox payload into the canonical [ProgressMutation] model; the engine then
 * owns state transitions and local reconciliation consistently for every
 * backend.
 */
@Single
class ProgressSyncEngine(
    @Provided private val syncOutboxDatabase: SyncOutboxDatabase,
    @Provided private val positionDatabase: PositionDatabase,
    @Provided private val linkedCopyWritesDatabase: LinkedCopyWritesDatabase,
    @Provided private val syncedReadingDatabase: SyncedReadingDatabase,
) {

    suspend fun push(
        entries: List<SyncOutboxEntry>,
        transport: ProgressSyncTransport,
        codec: ProgressOutboxCodec,
        identityResolver: ProgressIdentityResolver = ProgressIdentityResolver.Default,
        allowRebase: Boolean = true,
        requeueLocal: LocalProgressRequeue? = null,
        destination: ProgressDestinationScope = ProgressDestinationScope.Shared,
    ): ProgressPushSummary {
        val progressEntries = entries.filter { entry ->
            entry.entityType == SyncOutboxEntry.ENTITY_TYPE_READING_POSITION &&
                syncOutboxDatabase.getPending(entry.cloudUserId ?: "")
                    .any { it.mutationId == entry.mutationId }
        }
        if (progressEntries.isEmpty()) return ProgressPushSummary()

        progressEntries.forEach { entry ->
            syncOutboxDatabase.markDispatched(entry.mutationId)
        }

        val mutations = progressEntries.map(codec::decode)
        val mutationsById = mutations.associateBy { mutation -> mutation.mutationId }
        val results = try {
            transport.pushProgress(mutations)
        } catch (exception: CancellationException) {
            throw exception
        }
        val resultsByMutationId = results.associateBy { result -> result.mutationId }
        var acknowledgedCount = 0
        var conflictCount = 0
        var retryCount = 0
        var unresolvedCount = 0
        var droppedCount = 0
        val rebased = mutableListOf<SyncOutboxEntry>()

        progressEntries.forEach { entry ->
            // A choice may have superseded this request while it was in flight. Its late
            // response must not recreate a baseline or overwrite the chosen position.
            val stillOutstanding = syncOutboxDatabase.getPending(entry.cloudUserId ?: "")
                .any { it.mutationId == entry.mutationId }
            if (!stillOutstanding) return@forEach
            when (val result = resultsByMutationId[entry.mutationId]) {
                is ProgressPushResult.Accepted -> {
                    acknowledge(entry, result.version, destination)
                    recordWriteMarker(mutationsById[entry.mutationId], result.version)
                    acknowledgedCount++
                }

                is ProgressPushResult.Conflict -> {
                    val cloudRevision = result.remote.version?.toLongOrNull()
                    val mutation = mutationsById[entry.mutationId]
                    val ownWrite = isOwnNewerWrite(mutation, result.remote.sourceDevice?.id, result.remote.snapshot.timestamp)
                    if (allowRebase && cloudRevision != null &&
                        (ownWrite || isNewerAndFurtherReading(entry, mutation, result.remote))
                    ) {
                        // This device's own earlier upload is not a conflict, and newer reading further
                        // ahead settles by rule 3: it keeps its place and is sent again on the cloud's revision.
                        if (!ownWrite) {
                            // Rule 3's bar offers the other place; an open book learns of it only from the cloud copy.
                            val identity = identityResolver.resolve(result.remote)
                            positionDatabase.upsertRemotePosition(
                                result.remote.toPositionEntity(identity, pulledOrigin(result.remote, identity)),
                            )
                        }
                        rebased += rebaseOntoCloud(entry, cloudRevision)
                    } else {
                        preserveConflict(entry, result.remote, identityResolver, requeueLocal)
                        conflictCount++
                    }
                }

                is ProgressPushResult.Rejected -> if (result.permanent) {
                    // Sending it again can never succeed: the row goes, the place stays in position.
                    syncOutboxDatabase.delete(entry.mutationId)
                    droppedCount++
                } else {
                    scheduleRetry(entry, result)
                    retryCount++
                }

                null -> {
                    // An omitted result is an unresolved delivery outcome, not
                    // an acknowledgement. It remains dispatched for recovery.
                    unresolvedCount++
                }
            }
        }

        val again = if (rebased.isEmpty()) ProgressPushSummary() else
            push(rebased, transport, codec, identityResolver, allowRebase = false, requeueLocal = requeueLocal, destination = destination)
        return ProgressPushSummary(
            acknowledgedCount = acknowledgedCount + again.acknowledgedCount,
            conflictCount = conflictCount + again.conflictCount,
            retryCount = retryCount + again.retryCount,
            unresolvedCount = unresolvedCount + again.unresolvedCount,
            droppedCount = droppedCount + again.droppedCount,
        )
    }

    /**
     * The server stores its first answer per mutation id and replays it, so a write rejected once can only
     * go out again under a new id: the row is replaced by a pending copy on the cloud revision.
     */
    @OptIn(kotlin.uuid.ExperimentalUuidApi::class)
    private suspend fun rebaseOntoCloud(entry: SyncOutboxEntry, revision: Long): SyncOutboxEntry {
        val fresh = entry.copy(
            mutationId = kotlin.uuid.Uuid.random().toString(),
            baseRevision = revision,
            state = SyncOutboxEntry.STATE_PENDING,
            attemptCount = 0,
            nextAttemptAt = null,
            lastError = null,
        )
        syncOutboxDatabase.delete(entry.mutationId)
        syncOutboxDatabase.enqueue(fresh)
        return fresh
    }

    /** Same device wrote the cloud position and this write is not older: not a conflict. */
    private fun isOwnNewerWrite(mutation: ProgressMutation?, cloudDeviceId: String?, cloudTimestamp: Long?): Boolean {
        val own = mutation?.sourceDevice?.id ?: return false
        val local = mutation.snapshot.timestamp
        return own == cloudDeviceId && (local == null || cloudTimestamp == null || local >= cloudTimestamp)
    }

    /** Rule 3 for a rejected upload. An automatic linked-copy write still gives way instead. */
    private suspend fun isNewerAndFurtherReading(
        entry: SyncOutboxEntry,
        mutation: ProgressMutation?,
        remote: RemoteProgressSnapshot,
    ): Boolean {
        mutation ?: return false
        val stored = positionDatabase.getPositionByBookUuid(entry.entityId)
        if (stored?.origin == PositionEntity.ORIGIN_LINKED_COPY && stored.localGeneration == entry.localGeneration) return false
        val (mineTime, cloudTime) = ObservedTime.readingTimes(
            mutation.observedAt, mutation.snapshot.timestamp, remote.observedAt ?: remote.snapshot.updatedAt, remote.snapshot.timestamp,
        )
        return positionRule(mutation.snapshot.readingPlace(), mineTime, remote.snapshot.readingPlace(), cloudTime) == PositionRule.KeepThis
    }

    /**
     * Rows preserved before self-conflicts were recognised: when the cloud baseline was written by this
     * same device and the queued write is not older, rebase it onto that revision and let sync send it.
     */
    suspend fun reopenSelfConflicts(entries: List<SyncOutboxEntry>, codec: ProgressOutboxCodec) {
        entries.filter {
            it.entityType == SyncOutboxEntry.ENTITY_TYPE_READING_POSITION &&
                it.state == SyncOutboxEntry.STATE_CONFLICT_PRESERVED
        }.forEach { entry ->
            val baseline = positionDatabase.getRemotePositionByBookUuid(entry.entityId) ?: return@forEach
            val revision = baseline.remoteRevision ?: return@forEach
            val mutation = runCatching { codec.decode(entry) }.getOrNull()
            if (!isOwnNewerWrite(mutation, baseline.sourceDeviceId, baseline.timestamp)) return@forEach
            val superseded = syncOutboxDatabase.getPending(entry.cloudUserId ?: "").any {
                it.entityType == entry.entityType && it.entityId == entry.entityId &&
                    it.mutationId != entry.mutationId && it.localGeneration > entry.localGeneration
            }
            if (superseded) {
                syncOutboxDatabase.delete(entry.mutationId)
            } else {
                rebaseOntoCloud(entry, revision)
            }
        }
    }

    suspend fun applyRemote(
        remote: RemoteProgressSnapshot,
        accountId: String,
        identityResolver: ProgressIdentityResolver = ProgressIdentityResolver.Default,
        requeueLocal: LocalProgressRequeue? = null,
        destination: ProgressDestinationScope = ProgressDestinationScope.Shared,
    ): ProgressPullOutcome {
        val identity = identityResolver.resolve(remote)
        // Before every guard: a held or re-pulled snapshot is still reading another device did.
        recordSyncedReading(remote, identity)
        // The book has one remote baseline row for all destinations: another destination's open question is left alone.
        if (hasForeignBaseline(identity.localBookUuid, destination)) return ProgressPullOutcome.PreservedLocalProgress
        // A local choice can be queued after this pass bound the account. Protect those
        // unbound writes too; the next pass will bind and deliver them.
        val queued = if (destination.countsUnassignedRows) syncOutboxDatabase.getPendingIncludingUnassigned(accountId)
        else syncOutboxDatabase.getPending(accountId)
        val pendingRows = queued.filter { entry ->
            entry.entityType == SyncOutboxEntry.ENTITY_TYPE_READING_POSITION &&
                entry.entityId in setOfNotNull(
                    identity.localBookUuid,
                    identity.libraryBookId,
                    remote.remoteBookId,
                )
        }
        val hasPendingLocalProgress = pendingRows.isNotEmpty()

        val stored = positionDatabase.getPositionByBookUuid(identity.localBookUuid)
        val revision = remote.version?.toLongOrNull()
        if (revision != null && stored?.remoteRevision?.let { it > revision } == true) {
            return ProgressPullOutcome.PreservedLocalProgress
        }
        // Guard 3: re-pulling the same server snapshot leaves the stored row alone, including
        // its origin and observation time.
        if (!hasPendingLocalProgress && stored != null && stored.isSameSnapshotAs(remote)) {
            if (positionDatabase.deleteRemotePositionIfGeneration(identity.localBookUuid, stored.localGeneration, revision)) {
                return ProgressPullOutcome.AppliedToLocal
            }
            positionDatabase.upsertRemotePosition(remote.toPositionEntity(identity, pulledOrigin(remote, identity)))
            return ProgressPullOutcome.PreservedLocalProgress
        }
        val remotePosition = remote.toPositionEntity(
            identity = identity,
            origin = pulledOrigin(remote, identity),
        )
        val progressEntityIds = setOfNotNull(identity.localBookUuid, identity.libraryBookId, remote.remoteBookId)
        // The rule (docs/position-ask-backward-spec.md). An automatic linked-copy write still gives way.
        if (stored != null && stored.origin != PositionEntity.ORIGIN_LINKED_COPY) {
            val ownReading = stored.origin != PositionEntity.ORIGIN_REMOTE
            val sameDevice = stored.sourceDeviceId != null && stored.sourceDeviceId == remote.sourceDevice?.id
            // This device's own earlier upload with newer reading here is sent again, never asked about.
            val rule = if (ownReading && sameDevice && stored.isNewerOwnReadingThan(remote)) {
                PositionRule.KeepThis
            } else {
                val (localTime, cloudTime) = ObservedTime.readingTimes(
                    stored.observedAt, stored.timestamp, remotePosition.observedAt, remotePosition.timestamp,
                )
                positionRule(stored.readingPlace(), localTime, remotePosition.readingPlace(), cloudTime)
            }
            if (hasPendingLocalProgress) {
                // Unsent reading waits. Rows the server rejected earlier wait only while the rule leaves the
                // pair open: same place and keep-this settle them (spec: settled pairs leave nothing waiting).
                val settles = pendingRows.all { it.state == SyncOutboxEntry.STATE_CONFLICT_PRESERVED } &&
                    (rule == PositionRule.SamePlace || (rule == PositionRule.KeepThis && ownReading && requeueLocal != null))
                if (!settles) {
                    positionDatabase.upsertRemotePosition(remotePosition)
                    return ProgressPullOutcome.PreservedLocalProgress
                }
                pendingRows.forEach { entry -> syncOutboxDatabase.delete(entry.mutationId) }
            }
            when (rule) {
                PositionRule.MoveToOther -> Unit
                // A place that itself came from the cloud has no reading here to keep: a newer revision a
                // little further on replaces it (a PDF's pages are positions, so two pages on is "the same place").
                // Without audio a newer revision replaces it either way: only a car's saves step back by jitter.
                PositionRule.SamePlace -> if (ownReading || !(
                        isAhead(stored.readingPlace(), remotePosition.readingPlace()) ||
                            (stored.audioTimestampMs == null && stored.bookTimeMs == null && revision != null && revision > (stored.remoteRevision ?: Long.MAX_VALUE))
                        )
                ) {
                    // This device's position stays; it takes a newer cloud revision so its next write isn't stale.
                    // The row isn't rewritten, so the same download again changes nothing.
                    if (revision != null && revision > (stored.remoteRevision ?: Long.MIN_VALUE)) {
                        positionDatabase.updateRemoteRevision(identity.localBookUuid, revision, stored.localGeneration)
                    }
                    if (!positionDatabase.deleteRemotePositionIfGeneration(identity.localBookUuid, stored.localGeneration, revision)) {
                        positionDatabase.upsertRemotePosition(remotePosition)
                    }
                    return ProgressPullOutcome.PreservedLocalProgress
                }
                PositionRule.KeepThis -> {
                    positionDatabase.upsertRemotePosition(remotePosition)
                    // Rule 3: sent again. A position that itself came from the cloud isn't re-sent under this device.
                    if (ownReading) {
                        requeueLocal?.entry(stored, accountId, revision)?.let { queued ->
                            // The upload's time is the reading time the rule compares, not the time it was sent again.
                            syncOutboxDatabase.enqueue(queued.copy(
                                cloudUserId = accountId,
                                localGeneration = stored.localGeneration,
                                createdAt = stored.observedAt ?: stored.updatedAt ?: queued.createdAt,
                            ))
                        }
                    }
                    return ProgressPullOutcome.PreservedLocalProgress
                }
                // Rule 4: both positions are kept until the person chooses, at the next open.
                PositionRule.Ask -> {
                    positionDatabase.upsertRemotePosition(remotePosition)
                    return ProgressPullOutcome.PreservedLocalProgress
                }
            }
        }
        if (hasPendingLocalProgress) {
            positionDatabase.upsertRemotePosition(remotePosition)
            return ProgressPullOutcome.PreservedLocalProgress
        }
        val applied = if (destination.countsUnassignedRows) {
            positionDatabase.applyRemotePositionIfClean(
                position = remotePosition,
                expectedLocalGeneration = stored?.localGeneration,
                remoteAccountId = accountId,
                progressEntityIds = progressEntityIds,
            )
        } else {
            positionDatabase.applyRemotePositionIfCleanOfOwnRows(
                position = remotePosition,
                expectedLocalGeneration = stored?.localGeneration,
                remoteAccountId = accountId,
                progressEntityIds = progressEntityIds,
            )
        }
        return if (applied) {
            ProgressPullOutcome.AppliedToLocal
        } else {
            positionDatabase.upsertRemotePosition(remotePosition)
            ProgressPullOutcome.PreservedLocalProgress
        }
    }

    suspend fun refreshRemote(
        entries: List<SyncOutboxEntry>,
        accountId: String,
        transport: ProgressSyncTransport,
        codec: ProgressOutboxCodec,
        identityResolver: ProgressIdentityResolver = ProgressIdentityResolver.Default,
        requeueLocal: LocalProgressRequeue? = null,
        destination: ProgressDestinationScope = ProgressDestinationScope.Shared,
    ): Int {
        val progressEntries = entries.filter { entry ->
            entry.entityType == SyncOutboxEntry.ENTITY_TYPE_READING_POSITION
        }
        if (progressEntries.isEmpty()) return 0

        val remoteBookIds = progressEntries
            .map(codec::decode)
            .map { mutation -> mutation.remoteBookId }
            .toSet()
        return refreshRemoteBookIds(
            remoteBookIds = remoteBookIds,
            accountId = accountId,
            transport = transport,
            identityResolver = identityResolver,
            requeueLocal = requeueLocal,
            destination = destination,
        )
    }

    suspend fun refreshRemoteBookIds(
        remoteBookIds: Set<String>,
        accountId: String,
        transport: ProgressSyncTransport,
        identityResolver: ProgressIdentityResolver = ProgressIdentityResolver.Default,
        requeueLocal: LocalProgressRequeue? = null,
        destination: ProgressDestinationScope = ProgressDestinationScope.Shared,
    ): Int {
        if (remoteBookIds.isEmpty()) return 0

        val remoteSnapshots = transport.fetchProgress(remoteBookIds)
        remoteSnapshots.values.forEach { remote ->
            applyRemote(
                remote = remote,
                accountId = accountId,
                identityResolver = identityResolver,
                requeueLocal = requeueLocal,
                destination = destination,
            )
        }
        return remoteSnapshots.size
    }

    private suspend fun acknowledge(
        entry: SyncOutboxEntry,
        version: String?,
        destination: ProgressDestinationScope = ProgressDestinationScope.Shared,
    ) {
        version?.toLongOrNull()?.let { revision ->
            positionDatabase.updateRemoteRevision(
                bookUuid = entry.entityId,
                remoteRevision = revision,
                expectedLocalGeneration = entry.localGeneration,
            )
            entry.cloudUserId?.let { accountId ->
                syncOutboxDatabase.rebaseQueuedProgressBaseRevision(accountId, entry.entityId, revision)
            }
        }
        // The pre-push refresh preserved the old server candidate while this write
        // was dirty. Once the current generation is accepted it is no longer a conflict.
        if (!hasForeignBaseline(entry.entityId, destination)) {
            positionDatabase.deleteRemotePositionIfGeneration(entry.entityId, entry.localGeneration, version?.toLongOrNull())
        }
        syncOutboxDatabase.delete(entry.mutationId)
        // Older preserved conflicts of this book are settled by this newer reading, now accepted.
        syncOutboxDatabase.getPending(entry.cloudUserId ?: "").filter {
            it.entityType == entry.entityType && it.entityId == entry.entityId &&
                it.state == SyncOutboxEntry.STATE_CONFLICT_PRESERVED && it.localGeneration < entry.localGeneration
        }.forEach { syncOutboxDatabase.delete(it.mutationId) }
    }

    /**
     * For the books goal: the place another device reached, at the time it was read there (when the
     * server gives none, the time it arrived here), and a server's own finish at its time. Never this
     * device's own writing coming back; local only, nothing is pushed; a failure never breaks sync.
     */
    private suspend fun recordSyncedReading(remote: RemoteProgressSnapshot, identity: ProgressIdentity) {
        try {
            if (pulledOrigin(remote, identity) != PositionEntity.ORIGIN_REMOTE) return
            if (isOwnPositionPulledBack(remote, positionDatabase.getPositionByBookUuid(identity.localBookUuid))) return
            remote.snapshot.totalProgression?.let { progression ->
                val at = ObservedTime.toEpochMillis(remote.observedAt)
                    ?: ObservedTime.toEpochMillis(remote.snapshot.updatedAt)
                    ?: Clock.System.now().toEpochMilliseconds()
                syncedReadingDatabase.record(identity.localBookUuid, progression, at)
            }
            remote.finishedAtMillis?.let { at -> syncedReadingDatabase.record(identity.localBookUuid, 1.0, at) }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            // Only the goal misses this reading.
        }
    }

    /**
     * This device's own upload of [stored] (its own reading, not a pulled one) coming back: Parrot Cloud
     * by the source device id it keeps (local saves carry this device's id); otherwise as the linked-copy
     * guard matches a write: Storyteller by the timestamp sent, Audiobookshelf (which restamps writes)
     * by a value within 1%.
     */
    private fun isOwnPositionPulledBack(remote: RemoteProgressSnapshot, stored: PositionEntity?): Boolean {
        stored ?: return false
        if (stored.origin == PositionEntity.ORIGIN_REMOTE || stored.origin == PositionEntity.ORIGIN_LINKED_COPY) return false
        val pulledDevice = remote.sourceDevice?.id
        val ownDevice = stored.sourceDeviceId
        if (pulledDevice != null && ownDevice != null) return pulledDevice == ownDevice
        // Every upload since device ids (37.sqm) carries this device's id, and so does its stored row.
        if (pulledDevice != null) return false
        // Storyteller's marker is the timestamp the writer sent (no version); Parrot Cloud's is a revision.
        val ownMarker = if (remote.version == null) stored.timestamp?.toString() else null
        return EchoClassifier.isEcho(remote.marker, remote.snapshot.totalProgression, OwnWrite(ownMarker, stored.totalProgression))
    }

    /** A baseline row another destination left: [destination] does not own it, so it neither replaces nor deletes it. */
    private suspend fun hasForeignBaseline(bookUuid: String, destination: ProgressDestinationScope): Boolean {
        val owns = destination.ownsBaseline ?: return false
        val baseline = positionDatabase.getRemotePositionByBookUuid(bookUuid) ?: return false
        return !owns(baseline)
    }

    /** Guard 2: an echo of this device's own write into a linked copy isn't real reading. */
    private suspend fun pulledOrigin(
        remote: RemoteProgressSnapshot,
        identity: ProgressIdentity,
    ): String {
        val ownWrite = linkedCopyWritesDatabase
            .getWriteForBook(identity.localBookUuid, notBefore = writeLogCutoff())
            ?.let { write -> OwnWrite(write.marker, write.totalProgression) }
        val isEcho = EchoClassifier.isEcho(
            pulledMarker = remote.marker,
            pulledTotalProgression = remote.snapshot.totalProgression,
            ownWrite = ownWrite,
        )
        return if (isEcho) PositionEntity.ORIGIN_LINKED_COPY else PositionEntity.ORIGIN_REMOTE
    }

    /**
     * Parrot Cloud's marker is the revision acknowledged for our write into a linked copy.
     * It's recorded only when the acknowledged mutation carries the values we wrote.
     */
    private suspend fun recordWriteMarker(mutation: ProgressMutation?, version: String?) {
        if (mutation == null || version == null) return
        val write = linkedCopyWritesDatabase
            .getWriteForBook(mutation.entityId, notBefore = writeLogCutoff())
            ?: return
        if (write.marker != null) return
        val snapshot = mutation.snapshot
        val sameValues = write.locatorHref == snapshot.locator?.href &&
            write.totalProgression == snapshot.totalProgression &&
            write.audioMs == snapshot.audioTimestampMs
        if (sameValues) linkedCopyWritesDatabase.setMarker(write.targetKey, version)
    }

    private fun writeLogCutoff(): String =
        Clock.System.now().minus(WRITE_LOG_DAYS.days).toString()

    private suspend fun preserveConflict(
        entry: SyncOutboxEntry,
        remote: RemoteProgressSnapshot,
        identityResolver: ProgressIdentityResolver,
        requeueLocal: LocalProgressRequeue?,
    ) {
        val identity = identityResolver.resolve(remote)
        val stored = positionDatabase.getPositionByBookUuid(identity.localBookUuid)
        val pending = syncOutboxDatabase.getPending(entry.cloudUserId ?: "")
        val hasNewerWrite = pending.any {
            it.entityType == entry.entityType && it.entityId == entry.entityId &&
                it.mutationId != entry.mutationId && it.localGeneration > entry.localGeneration
        }
        if (stored?.origin == PositionEntity.ORIGIN_LINKED_COPY &&
            stored.localGeneration == entry.localGeneration && !hasNewerWrite
        ) {
            // An automatic write from another linked copy lost to newer reading on that
            // server (Storyteller's 409, guard 13). That's the right outcome, not a choice
            // for the person: the server's position replaces ours, and nothing is retried.
            val origin = pulledOrigin(remote, identity)
            val applied = positionDatabase.resolvePositionConflict(
                position = remote.toPositionEntity(identity, origin).copy(
                    localGeneration = stored.localGeneration + 1L,
                ),
                mutation = null,
                expectedLocalGeneration = entry.localGeneration,
                destinationId = entry.cloudUserId,
            )
            if (applied) {
                syncOutboxDatabase.delete(entry.mutationId)
                recordSyncedReading(remote, identity)
                return
            }
        }
        // Marked first, so the rule can settle it at once (same place, or keep-this sent again).
        syncOutboxDatabase.markConflict(
            mutationId = entry.mutationId,
            error = "Remote progress conflict",
        )
        applyRemote(
            remote = remote,
            accountId = entry.cloudUserId ?: "",
            identityResolver = identityResolver,
            requeueLocal = requeueLocal,
        )
    }

    private suspend fun scheduleRetry(
        entry: SyncOutboxEntry,
        result: ProgressPushResult.Rejected,
    ) {
        val delaySeconds = syncRetryDelaySeconds(entry.attemptCount, result.retryAfterMillis)
        syncOutboxDatabase.recordFailure(
            mutationId = entry.mutationId,
            nextAttemptAt = Clock.System.now().plus(delaySeconds.seconds).toString(),
            error = entry.refusalReason(result.reason) ?: result.reason,
        )
    }

    private companion object {
        const val WRITE_LOG_DAYS = 7
    }
}

/**
 * What a destination shares with the others. A book has one unassigned queue (bound to Parrot Cloud at its next sync) and
 * one remote baseline row. A destination that sends only its own queue (KOReader sync) must not let the unassigned rows
 * make its pulls look dirty, and must leave a baseline it did not write alone ([ownsBaseline]; null: it owns every baseline).
 */
data class ProgressDestinationScope(
    val countsUnassignedRows: Boolean = true,
    val ownsBaseline: ((PositionEntity) -> Boolean)? = null,
) {
    companion object {
        val Shared = ProgressDestinationScope()
    }
}

fun interface ProgressOutboxCodec {
    fun decode(entry: SyncOutboxEntry): ProgressMutation
}

/** Builds the destination's outbox row for a local position that must go out again. */
fun interface LocalProgressRequeue {
    suspend fun entry(local: PositionEntity, accountId: String, baseRevision: Long?): SyncOutboxEntry?
}

fun interface ProgressIdentityResolver {
    suspend fun resolve(remote: RemoteProgressSnapshot): ProgressIdentity

    companion object {
        val Default = ProgressIdentityResolver { remote ->
            val localBookUuid = remote.entityId
                ?: remote.libraryBookId
                ?: remote.remoteBookId
            ProgressIdentity(
                localBookUuid = localBookUuid,
                libraryBookId = remote.libraryBookId,
            )
        }
    }
}

data class ProgressIdentity(
    val localBookUuid: String,
    /** Only meaningful for books in your library; the database decides what it stores. */
    val libraryBookId: String?,
)

data class ProgressPushSummary(
    val acknowledgedCount: Int = 0,
    val conflictCount: Int = 0,
    val retryCount: Int = 0,
    val unresolvedCount: Int = 0,
    /** Writes the destination refused for good: their outbox rows are gone, the places stay. */
    val droppedCount: Int = 0,
)

enum class ProgressPullOutcome {
    AppliedToLocal,
    PreservedLocalProgress,
}

private fun com.retro99.sync.domain.ProgressSnapshot.readingPlace() =
    ReadingPlace(locator?.href, position, totalProgression, bookTimeMs, audioTimestampMs, chapterIndex)

/** Own reading (not a pulled or echoed value) that happened after the cloud's. Unknown times: not newer. */
private fun PositionEntity.isNewerOwnReadingThan(remote: RemoteProgressSnapshot): Boolean {
    val cloudTime = remote.snapshot.timestamp ?: return false
    val localTime = timestamp ?: return false
    return origin != PositionEntity.ORIGIN_REMOTE && origin != PositionEntity.ORIGIN_LINKED_COPY && localTime > cloudTime
}

/** The same server write (timestamp or revision) at the same place. */
private fun PositionEntity.isSameSnapshotAs(remote: RemoteProgressSnapshot): Boolean {
    val snapshot = remote.snapshot
    val revision = remote.version?.toLongOrNull()
    // Revisions are authoritative when both snapshots carry one. Equal timestamps
    // must not hide a newer cloud revision (and leave the next write on an old base).
    val sameWrite = if (revision != null && remoteRevision != null) {
        revision == remoteRevision
    } else {
        snapshot.timestamp != null && snapshot.timestamp == timestamp
    }
    return sameWrite &&
        locatorHref == snapshot.locator?.href &&
        cssSelector == snapshot.locator?.cssSelector &&
        progression == snapshot.progression &&
        totalProgression == snapshot.totalProgression &&
        audioTimestampMs == snapshot.audioTimestampMs &&
        bookTimeMs == snapshot.bookTimeMs &&
        chapterIndex == snapshot.chapterIndex &&
        position == snapshot.position &&
        ebookLocationRaw == snapshot.ebookLocationRaw
}

private fun RemoteProgressSnapshot.toPositionEntity(
    identity: ProgressIdentity,
    origin: String,
): PositionRecord {
    return PositionRecord(
        bookUuid = identity.localBookUuid,
        libraryBookId = identity.libraryBookId,
        remoteRevision = version?.toLongOrNull(),
        timestamp = snapshot.timestamp,
        createdAt = snapshot.createdAt,
        updatedAt = snapshot.updatedAt,
        locatorHref = snapshot.locator?.href,
        locatorType = snapshot.locator?.type,
        locatorTitle = snapshot.locator?.title,
        locatorTarget = snapshot.locator?.target,
        cssSelector = snapshot.locator?.cssSelector,
        audioTimestampMs = snapshot.audioTimestampMs,
        chapterIndex = snapshot.chapterIndex,
        progression = snapshot.progression,
        totalChapters = snapshot.totalChapters,
        totalDurationMs = snapshot.totalDurationMs,
        totalProgression = snapshot.totalProgression,
        bookTimeMs = snapshot.bookTimeMs,
        ebookLocationRaw = snapshot.ebookLocationRaw,
        position = snapshot.position,
        sourceDeviceId = sourceDevice?.id,
        deviceName = sourceDevice?.name,
        origin = origin,
        observedAt = ObservedTime.normalize(observedAt ?: snapshot.updatedAt),
    )
}

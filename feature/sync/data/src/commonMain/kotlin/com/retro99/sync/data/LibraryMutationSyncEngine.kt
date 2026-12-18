package com.retro99.sync.data

import com.retro99.database.api.sync.SyncOutboxDatabase
import com.retro99.database.api.sync.SyncOutboxEntry
import com.retro99.sync.domain.BookIdentityRepair
import com.retro99.sync.domain.LibraryBookMerger
import com.retro99.sync.domain.LibraryMutationSyncTransport
import com.retro99.sync.domain.SyncMutationRequest
import com.retro99.sync.domain.SyncMutationResponse
import co.touchlab.kermit.Logger
import kotlinx.coroutines.CancellationException
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds

/**
 * Shared state machine for non-progress library-mutation outbox entries.
 *
 * The transport only performs RPC mapping. Backend-specific metadata updates
 * are supplied through [LibraryMutationApplier], while dispatch state, retry
 * scheduling, and unresolved-result handling remain centralized here.
 */
@Single
class LibraryMutationSyncEngine(
    @Provided private val syncOutboxDatabase: SyncOutboxDatabase,
    @Provided private val libraryBookMerger: LibraryBookMerger,
    @Provided private val identityRepair: BookIdentityRepair,
) {
    private val logger = Logger.withTag("LibraryMutationSyncEngine")

    suspend fun push(
        entries: List<SyncOutboxEntry>,
        transport: LibraryMutationSyncTransport,
        applier: LibraryMutationApplier,
        cursor: String?,
        preparePartition: suspend (List<SyncOutboxEntry>) -> List<SyncOutboxEntry> = { it },
    ): LibraryMutationPushSummary {
        if (entries.isEmpty()) return LibraryMutationPushSummary()

        entries.forEach { entry ->
            syncOutboxDatabase.markDispatched(entry.mutationId)
        }

        val requests = entries.map { entry ->
            SyncMutationRequest(
                mutationId = entry.mutationId,
                entityType = entry.entityType,
                entityId = entry.entityId,
                operation = entry.operation,
                payload = entry.payload,
                baseRevision = entry.baseRevision,
                createdAt = entry.createdAt,
            )
        }
        val snapshots = entries.associateBy { it.mutationId }
        val skipped = mutableSetOf<String>()
        val responses = try {
            transport.pushPrepared(requests, cursor) { partition ->
                val ready = preparePartition(partition.map { snapshots.getValue(it.mutationId) })
                    .mapTo(mutableSetOf()) { it.mutationId }
                partition.filter { request ->
                    if (request.mutationId in ready) true else {
                        skipped += request.mutationId
                        false
                    }
                }
            }
        } catch (exception: CancellationException) {
            throw exception
        }
        val responsesByMutationId = responses.associateBy { response -> response.mutationId }
        var acknowledgedCount = 0
        var conflictCount = 0
        var retryCount = 0
        var unresolvedCount = 0
        var droppedInvalidSessionCount = 0

        entries.filterNot { it.mutationId in skipped }.forEach { entry ->
            when (val response = responsesByMutationId[entry.mutationId]) {
                null -> unresolvedCount++

                else -> when (response.status) {
                    STATUS_ACCEPTED -> {
                        applier.onAccepted(entry, response)
                        syncOutboxDatabase.delete(entry.mutationId)
                        acknowledgedCount++
                    }

                    STATUS_DUPLICATE -> {
                        val existingBookId = response.existingBookId
                        if (existingBookId == null) {
                            scheduleRetry(entry, response)
                            retryCount++
                        } else {
                            // The surviving book first, so the merge has a row to move onto.
                            applier.onDuplicate(entry, response)
                            libraryBookMerger.merge(fromId = entry.entityId, intoId = existingBookId)
                            // The merge already dropped this upsert; deleting again is a no-op.
                            syncOutboxDatabase.delete(entry.mutationId)
                            acknowledgedCount++
                        }
                    }

                    STATUS_CONFLICT -> {
                        applier.onConflict(entry, response)
                        val revivalBase = applier.revivalBase(entry, response)
                        if (response.reason == REASON_HASH_TAKEN) {
                            // A live book of this file is not this one and the server could not hand it over (when it
                            // can, it answers duplicate and the book is merged into it). Reviving the deleted row
                            // would meet the same book again, and dropping the upsert would lose the book: park it.
                            logger.w { "Library book ${entry.entityId} met a live book of the same file; it needs attention" }
                            syncOutboxDatabase.markConflict(entry.mutationId, REASON_HASH_TAKEN)
                        } else if (revivalBase != null && entry.attemptCount + 1 >= MAX_IDENTITY_REPAIR_ATTEMPTS) {
                            // The same answer again and again: stop instead of looping.
                            logger.w { "Library book ${entry.entityId} could not be revived after ${entry.attemptCount + 1} tries; it needs attention" }
                            syncOutboxDatabase.markConflict(entry.mutationId, "Revival kept failing")
                        } else if (revivalBase != null) {
                            // Parrot Cloud holds this book deleted: the same upsert, based on that revision, revives it.
                            syncOutboxDatabase.updateBaseRevision(entry.mutationId, revivalBase)
                            syncOutboxDatabase.recordFailure(
                                mutationId = entry.mutationId,
                                nextAttemptAt = Clock.System.now().toString(),
                                error = "Revive the deleted book",
                            )
                            retryCount++
                        } else if (applier.discardsConflict(entry)) {
                            // The applier settled it and queued whatever must be sent next.
                            syncOutboxDatabase.delete(entry.mutationId)
                        } else {
                            syncOutboxDatabase.markConflict(
                                mutationId = entry.mutationId,
                                error = response.reason ?: "Remote mutation conflict",
                            )
                        }
                        conflictCount++
                    }

                    else -> if (isInvalidDecision(entry, response)) {
                        // Parrot Cloud keeps only never and skip: this decision can never be sent, so drop it.
                        syncOutboxDatabase.delete(entry.mutationId)
                    } else if (isInvalidSession(entry, response)) {
                        // The same fields are refused under every id, so a reopen cannot make it valid: drop it.
                        logger.w { "A reading session was rejected as invalid (${response.reason}); dropped from the outbox" }
                        droppedInvalidSessionCount++
                        syncOutboxDatabase.delete(entry.mutationId)
                    } else if (isRefusedSession(entry, response)) {
                        // Any other refusal of a session: preserved, so the bounded reopen (SyncOutboxEntry.REOPEN_LIMIT) decides,
                        // not a retry that never ends and always counts as waiting.
                        syncOutboxDatabase.markConflict(entry.mutationId, response.reason ?: "Remote mutation rejected")
                        conflictCount++
                    } else {
                        val repairFailure = repairIdentity(entry, response)
                        if (repairFailure == null) {
                            // The book was renamed or fingerprinted and its upsert queued afresh: this one is spent.
                            syncOutboxDatabase.delete(entry.mutationId)
                        } else if (isIdentityRejection(entry, response) &&
                            entry.attemptCount + 1 >= MAX_IDENTITY_REPAIR_ATTEMPTS
                        ) {
                            // A repair that cannot succeed (a book the server has a revision for) would retry forever.
                            logger.w { "Library book ${entry.entityId} stays rejected ($repairFailure) after ${entry.attemptCount + 1} tries; it needs attention" }
                            syncOutboxDatabase.markConflict(entry.mutationId, repairFailure)
                        } else {
                            scheduleRetry(entry, response, repairFailure)
                        }
                        retryCount++
                    }
                }
            }
        }

        return LibraryMutationPushSummary(
            acknowledgedCount = acknowledgedCount,
            conflictCount = conflictCount,
            retryCount = retryCount,
            unresolvedCount = unresolvedCount,
            droppedInvalidSessionCount = droppedInvalidSessionCount,
        )
    }

    /**
     * Asks [identityRepair] to put right a library book the server rejected for its id or its missing
     * fingerprint. Null when it did (the entry is replaced); else why not, and the entry stays. It runs once
     * per rejection and a repaired book is no longer rejected for the same reason, so it cannot loop.
     */
    private suspend fun repairIdentity(entry: SyncOutboxEntry, response: SyncMutationResponse): String? {
        val reason = response.reason
        if (reason == null || !isIdentityRejection(entry, response)) return response.reason
        return try {
            if (identityRepair.repair(entry.entityId, reason)) null else reason
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: Exception) {
            "$reason (repair failed: ${exception.message})"
        }
    }

    private fun isInvalidDecision(entry: SyncOutboxEntry, response: SyncMutationResponse): Boolean =
        response.status == STATUS_REJECTED &&
            entry.entityType == SyncOutboxEntry.ENTITY_TYPE_BOOK_LINK_DECISION &&
            response.reason == "invalid_link_decision"

    private fun isInvalidSession(entry: SyncOutboxEntry, response: SyncMutationResponse): Boolean =
        response.status == STATUS_REJECTED &&
            entry.entityType == SyncOutboxEntry.ENTITY_TYPE_READING_SESSION &&
            response.reason == "reading_session_fields_required"

    private fun isRefusedSession(entry: SyncOutboxEntry, response: SyncMutationResponse): Boolean =
        response.status == STATUS_REJECTED && entry.entityType == SyncOutboxEntry.ENTITY_TYPE_READING_SESSION

    private fun isIdentityRejection(entry: SyncOutboxEntry, response: SyncMutationResponse): Boolean =
        response.status == STATUS_REJECTED &&
            entry.entityType == SyncOutboxEntry.ENTITY_TYPE_LIBRARY_BOOK &&
            entry.operation == SyncOutboxEntry.OPERATION_UPSERT &&
            (response.reason == BookIdentityRepair.REASON_ID_MISMATCH ||
                response.reason == BookIdentityRepair.REASON_IDENTITY_REQUIRED)

    private suspend fun scheduleRetry(
        entry: SyncOutboxEntry,
        response: SyncMutationResponse,
        error: String? = response.reason,
    ) {
        val delaySeconds = syncRetryDelaySeconds(entry.attemptCount, response.retryAfterMillis)
        syncOutboxDatabase.recordFailure(
            mutationId = entry.mutationId,
            nextAttemptAt = Clock.System.now().plus(delaySeconds.seconds).toString(),
            error = entry.refusalReason(error ?: response.reason) ?: "Remote mutation rejected",
        )
    }

    internal companion object {
        /** After this many failed repairs of one rejected upsert the entry stops retrying and needs attention. */
        const val MAX_IDENTITY_REPAIR_ATTEMPTS = 5

        /** The server's reason when a live book of the same file already exists under another id. */
        private const val REASON_HASH_TAKEN = "library_book_hash_taken"

        private const val STATUS_ACCEPTED = "accepted"
        private const val STATUS_CONFLICT = "conflict"
        private const val STATUS_REJECTED = "rejected"
        private const val STATUS_DUPLICATE = "duplicate"
    }
}

interface LibraryMutationApplier {
    suspend fun onAccepted(
        entry: SyncOutboxEntry,
        response: SyncMutationResponse,
    )

    suspend fun onConflict(
        entry: SyncOutboxEntry,
        response: SyncMutationResponse,
    )

    /**
     * True when [onConflict] settles conflicts of this kind itself, so the conflicting
     * entry is dropped instead of being kept in the outbox.
     */
    fun discardsConflict(entry: SyncOutboxEntry): Boolean = false

    /**
     * The server holds the book of this conflicting upsert as deleted: the revision its revival must
     * be based on, so the entry is sent again on it. Null when the book is alive there.
     */
    suspend fun revivalBase(
        entry: SyncOutboxEntry,
        response: SyncMutationResponse,
    ): Long? = null

    /** Saves the server's copy of the book that [entry] duplicates. */
    suspend fun onDuplicate(
        entry: SyncOutboxEntry,
        response: SyncMutationResponse,
    )
}

data class LibraryMutationPushSummary(
    val acknowledgedCount: Int = 0,
    val conflictCount: Int = 0,
    val retryCount: Int = 0,
    val unresolvedCount: Int = 0,
    /** Reading sessions the server refused as invalid and this phone dropped: they stay in local statistics and never reach Parrot Cloud (QA-BUG-1143). A count above zero is an error record. */
    val droppedInvalidSessionCount: Int = 0,
)

package com.retro99.sync.data

import com.retro99.database.api.sync.SyncOutboxDatabase
import com.retro99.database.api.sync.SyncOutboxEntry
import kotlin.time.Clock
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

/**
 * Shared account-scoped preparation and candidate selection for one sync pass.
 *
 * The database remains the source of retry timing and account ownership. This
 * layer prunes superseded reading checkpoints before applying the batch limit.
 * Unsupported mutations and unresolved preserved conflicts remain untouched.
 */
@Single
class SyncOutboxPreflight(
    @Provided private val database: SyncOutboxDatabase,
) {
    private val parkedWarning = ParkedCountWarning()

    suspend fun bindUnassignedMutations(remoteAccountId: String) {
        database.bindUnassignedMutations(remoteAccountId)
    }

    /** A live row from a new pull lets a twice-refused change retry without reopening it on every pass. */
    suspend fun reviveRefusedChangesForBooks(remoteAccountId: String, bookIds: Set<String>, bookOf: BookReferences) {
        if (bookIds.isEmpty()) return
        database.settleParked(database.getPending(remoteAccountId), remoteAccountId, bookOf, bookIds)
    }

    suspend fun selectEligible(
        remoteAccountId: String,
        maxEntries: Int,
        now: String = Clock.System.now().toString(),
        capability: SyncOutboxCapability = SyncOutboxCapability.All,
        bookOf: BookReferences = PayloadBookReferences,
    ): List<SyncOutboxEntry> {
        require(maxEntries >= 0) { "Maximum outbox candidates cannot be negative" }
        if (maxEntries == 0) return emptyList()

        // Select the latest reading before applying the batch limit. Sending every old
        // checkpoint (especially in a one-item batch) leaves the server many pages behind.
        val pending = database.settleParked(database.dropSettledRefusals(database.getPending(remoteAccountId), bookOf), remoteAccountId, bookOf)
            .also { parkedWarning.check(it) }
        val progress = pending.filter { entry ->
            entry.entityType == SyncOutboxEntry.ENTITY_TYPE_READING_POSITION &&
                entry.state in setOf(SyncOutboxEntry.STATE_PENDING, SyncOutboxEntry.STATE_DISPATCHED) &&
                capability.supports(entry)
        }
        progress.groupBy { it.entityId }.values.forEach { writes ->
            val newest = writes.withIndex().maxWithOrNull(
                compareBy({ it.value.localGeneration }, { it.index }),
            )?.value ?: return@forEach
            writes.filter { it.mutationId != newest.mutationId }.forEach { old ->
                database.delete(old.mutationId)
            }
        }

        val queue = pending.filter { capability.supports(it) }
        val eligibleNow = database.getEligible(remoteAccountId, now)
            .filter { entry ->
                entry.state == SyncOutboxEntry.STATE_PENDING ||
                    entry.state == SyncOutboxEntry.STATE_DISPATCHED
            }
            .filter { entry -> capability.supports(entry) }
        // A change whose book can never land ends here, unsent (docs/sync-book-dependency-plan.md, round 2).
        val eligibleIds = eligibleNow.mapTo(mutableSetOf()) { it.mutationId }
        val parked = mutableSetOf<String>()
        queue.filter { it.state == SyncOutboxEntry.STATE_PENDING || it.state == SyncOutboxEntry.STATE_DISPATCHED }.forEach { entry ->
            val missing = entry.neverLandsBecause(queue, eligibleIds, bookOf) ?: return@forEach
            database.parkForMissingBook(entry, bookOf.libraryBookOf(entry), missing, queue)
            parked += entry.mutationId
        }
        val eligible = eligibleNow.filter { it.mutationId !in parked }
        // A change that names a book still queued (backing off or cut off) waits for it: sent first, the server would
        // answer library_book_not_found and keep that answer for the mutation id (QA-BUG-1060).
        val holding = queue.holdingBookIds()
        return database.renewRefusedForMissingBook(eligible.readyForBatch(maxEntries, holding, bookOf))
    }

    suspend fun pendingCount(
        remoteAccountId: String,
        capability: SyncOutboxCapability = SyncOutboxCapability.All,
    ): Int {
        return database.getPending(remoteAccountId)
            .count { entry -> capability.supports(entry) && !entry.isParkedForMissingBook() && !entry.isFinalRefusal() }
    }
}

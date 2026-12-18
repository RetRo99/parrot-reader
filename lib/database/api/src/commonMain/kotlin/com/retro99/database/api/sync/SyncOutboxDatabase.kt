package com.retro99.database.api.sync

import com.retro99.database.api.DataClearable
import kotlin.time.Clock
import kotlin.time.Instant

interface SyncOutboxDatabase : DataClearable {

    suspend fun enqueue(entry: SyncOutboxEntry)

    suspend fun bindUnassignedMutations(cloudUserId: String)

    suspend fun getPending(cloudUserId: String): List<SyncOutboxEntry>

    /** Read-only preview, including local changes awaiting their first account binding. */
    suspend fun getPendingIncludingUnassigned(cloudUserId: String): List<SyncOutboxEntry> = getPending(cloudUserId)

    /** Preserved reading-position conflicts for a book, whichever account queued them. */
    suspend fun getPreservedProgressConflicts(bookUuid: String): List<SyncOutboxEntry> = emptyList()

    suspend fun getEligible(
        cloudUserId: String,
        now: String,
    ): List<SyncOutboxEntry> {
        return getPending(cloudUserId)
    }

    suspend fun updateBaseRevision(mutationId: String, baseRevision: Long)

    suspend fun rebaseQueuedProgressBaseRevision(cloudUserId: String, bookUuid: String, baseRevision: Long)

    suspend fun markDispatched(mutationId: String)

    suspend fun markConflict(mutationId: String, error: String)

    /**
     * Puts preserved library_book, reading_session and book_link_decision rows back in the
     * queue, so the next push sends them once more instead of keeping them for good: under a new id, at most
     * [SyncOutboxEntry.REOPEN_LIMIT] times per row and not within [SyncOutboxEntry.REOPEN_SPACING] of the last reopen
     * ([SyncOutboxEntry.reopenDueAt]). A row that used up its reopens stays preserved ([SyncOutboxEntry.isFinalRefusal]).
     */
    suspend fun reopenPreservedNonProgressConflicts(cloudUserId: String, now: Instant = Clock.System.now()) {}

    suspend fun delete(mutationId: String)

    suspend fun deleteByEntityType(entityType: String)

    suspend fun recordFailure(
        mutationId: String,
        nextAttemptAt: String,
        error: String,
    )

    /**
     * Gives a queued mutation a new id in one statement: its place in the queue, attempt count and retry time stay.
     * The state goes back to pending and the last error becomes [lastError] (cleared when null).
     */
    suspend fun renewMutationId(mutationId: String, newMutationId: String, lastError: String? = null) {
        throw UnsupportedOperationException("renewMutationId must be one atomic write")
    }

    suspend fun coalesce(entityType: String, entityId: String, entry: SyncOutboxEntry)

    override suspend fun clearAllData()
}

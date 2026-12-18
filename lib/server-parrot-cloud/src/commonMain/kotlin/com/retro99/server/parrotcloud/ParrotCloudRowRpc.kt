package com.retro99.server.parrotcloud

import co.touchlab.kermit.Logger
import com.retro99.database.api.pen.PEN_STROKE_CAP_REFUSED
import com.retro99.database.api.sync.SyncOutboxDatabase
import com.retro99.database.api.sync.SyncOutboxEntry
import com.retro99.sync.domain.SyncMutationRequest
import com.retro99.sync.domain.SyncMutationResponse
import kotlinx.coroutines.CancellationException

/**
 * What [ParrotCloudShelvesSync] and [ParrotCloudBookOverrideSync] share: outbox kinds pushed with
 * their own RPC, [rpc]. Until the server has it, the call answers "function not found": the kinds
 * are then off for [RECHECK_MS], quietly. Their queued entries are dropped (the rows stay unsynced
 * and go up once the call exists), and every other kind syncs as before.
 */
internal class ParrotCloudRowRpc(
    private val rpc: String,
    private val entityTypes: Set<String>,
    // Reasons the server gives again for the same row: it is marked synced at revision 0, so passes do not send it again.
    private val permanentRejections: Set<String>,
    private val syncOutboxDatabase: SyncOutboxDatabase,
    private val log: Logger,
    private val skippedWhat: String,
    // Entries that cannot be sent now (the call is missing) stay queued and are retried when the server may have it,
    // instead of leaving the outbox. For kinds whose rows cannot be re-queued from the table, such as a delete.
    private val keepQueuedWhileMissing: Boolean = false,
) {
    private var unavailableUntilMs = 0L

    fun isAvailable(nowMs: Long): Boolean = nowMs >= unavailableUntilMs

    /**
     * Sends each entry of these kinds with its row as it is now ([currentPayload]); a delete goes as it
     * is when [keepsDelete]. Anything else (an upsert whose row is gone) leaves the outbox.
     */
    suspend fun preparePush(
        entries: List<SyncOutboxEntry>,
        currentPayload: suspend (SyncOutboxEntry) -> String?,
        keepsDelete: (SyncOutboxEntry) -> Boolean,
    ): List<SyncOutboxEntry> = entries.mapNotNull { entry ->
        if (entry.entityType !in entityTypes) return@mapNotNull entry
        val current = currentPayload(entry)
        when {
            current != null -> entry.copy(operation = SyncOutboxEntry.OPERATION_UPSERT, payload = current)
            entry.operation == SyncOutboxEntry.OPERATION_DELETE && keepsDelete(entry) -> entry
            else -> {
                syncOutboxDatabase.delete(entry.mutationId)
                null
            }
        }
    }

    /** One call to [rpc] through [call] with all of [mutations]. */
    suspend fun push(
        mutations: List<SyncMutationRequest>,
        nowMs: Long,
        call: suspend (List<SyncMutationRequest>) -> List<SyncMutationResponse>,
    ): List<SyncMutationResponse> {
        if (mutations.isEmpty()) return emptyList()
        if (!isAvailable(nowMs)) return mutations.map { it.notSent(nowMs) }
        return try {
            call(mutations).map {
                // Same mark as the batch error below (QA-BUG-2228): refused at the storage cap, tried again once per launch.
                val revision = if (it.reason == STORAGE_LIMIT) PEN_STROKE_CAP_REFUSED else 0L
                it.acceptedIfRejectedFor(permanentRejections, revision)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            if (error.isMissingRpc()) {
                unavailableUntilMs = nowMs + RECHECK_MS
                log.i { "$rpc is not on the server yet; $skippedWhat skipped" }
                mutations.map { it.notSent(nowMs) }
            } else {
                // The account is over its storage cap through other data: an upload is refused (it stays on this phone and is counted for
                // the account screen) instead of retried in a loop; the next launch tries it once more. An erase is not sent into the cap, so it waits.
                // Depends on the server's message text: the P0001 raise in 20261015140300_parrot_cloud_sync_lifetime_caps.sql says exactly
                // "cloud_account_storage_limit" (P0001 alone is shared with other raises); pinned by ParrotCloudPenStrokeSyncTest.
                val overCap = STORAGE_LIMIT in permanentRejections && STORAGE_LIMIT in error.message.orEmpty()
                mutations.map { mutation ->
                    if (overCap && mutation.operation == SyncOutboxEntry.OPERATION_UPSERT) {
                        return@map SyncMutationResponse(mutation.mutationId, "accepted", revision = PEN_STROKE_CAP_REFUSED, payload = null, reason = STORAGE_LIMIT)
                    }
                    SyncMutationResponse(
                        mutationId = mutation.mutationId,
                        status = "retry_later",
                        revision = null,
                        payload = null,
                        reason = "$rpc failed: ${error.message}",
                    )
                }
            }
        }
    }

    private fun SyncMutationRequest.notSent(nowMs: Long): SyncMutationResponse =
        if (!keepQueuedWhileMissing) dropped()
        else SyncMutationResponse(
            mutationId = mutationId, status = "retry_later", revision = null, payload = null,
            reason = "$rpc is not on the server yet", retryAfterMillis = (unavailableUntilMs - nowMs).coerceAtLeast(60_000L),
        )

    /** The (kind, id) of every entry of these kinds still queued. */
    suspend fun pendingKeys(cloudUserId: String): Set<Pair<String, String>> =
        syncOutboxDatabase.getPendingIncludingUnassigned(cloudUserId)
            .filter { it.entityType in entityTypes }
            .mapTo(mutableSetOf()) { it.entityType to it.entityId }

    private companion object {
        const val RECHECK_MS = 6 * 60 * 60_000L
        const val STORAGE_LIMIT = "cloud_account_storage_limit"
    }
}

// Answered as accepted without a revision: the engine deletes the entry and the row stays unsynced.
private fun SyncMutationRequest.dropped() =
    SyncMutationResponse(mutationId = mutationId, status = "accepted", revision = null, payload = null, reason = null)

/** A mutation the server refuses for good ([reasons]) is answered as accepted at [revision]. */
internal fun SyncMutationResponse.acceptedIfRejectedFor(reasons: Set<String>, revision: Long?): SyncMutationResponse =
    if (status == "rejected" && reason in reasons) copy(status = "accepted", revision = revision) else this

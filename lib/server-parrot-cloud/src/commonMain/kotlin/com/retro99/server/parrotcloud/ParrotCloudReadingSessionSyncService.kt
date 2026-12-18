package com.retro99.server.parrotcloud

import com.retro99.server.api.SyncJson
import com.retro99.database.api.statistics.ReadingSessionDatabase
import com.retro99.database.api.statistics.ReadingSessionEntity
import com.retro99.database.api.sync.SyncCheckpoint
import com.retro99.database.api.sync.SyncCheckpointDatabase
import com.retro99.database.api.sync.SyncOutboxDatabase
import com.retro99.database.api.sync.SyncOutboxEntry
import kotlinx.serialization.encodeToString
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single
import kotlin.time.Clock

/**
 * Sweeps local reading sessions into the sync outbox for Parrot Cloud.
 *
 * Statistics live only on-device and the local database is recreated from
 * scratch whenever its schema version changes, so sessions carry no sync
 * identity column and cannot grow one safely. Instead a durable per-account
 * checkpoint remembers the highest local session id already enqueued:
 *
 * - the first sweep for an account backfills the full local history,
 * - later sweeps enqueue only sessions recorded since the previous sweep,
 * - a crash between enqueueing and checkpointing only re-enqueues rows, whose
 *   derived session ids collapse again on the server.
 */
@Single
class ParrotCloudReadingSessionSyncService(
    @Provided private val readingSessionDatabase: ReadingSessionDatabase,
    @Provided private val syncOutboxDatabase: SyncOutboxDatabase,
    @Provided private val syncCheckpointDatabase: SyncCheckpointDatabase,
) {

    suspend fun enqueueNewSessions(cloudUserId: String) {
        var lastSweptId = lastSweptId(cloudUserId)
        while (true) {
            val sessions = readingSessionDatabase.getSessionsAfterId(lastSweptId, SWEEP_CHUNK_SIZE)
            if (sessions.isEmpty()) break
            sessions.filter { session -> session.hasSyncableIdentity() }
                .forEach { session ->
                    syncOutboxDatabase.enqueue(session.toSyncOutboxEntry(cloudUserId))
                }
            lastSweptId = sessions.last().id
            saveLastSweptId(cloudUserId, lastSweptId)
        }
    }

    /**
     * A session just pulled from Parrot Cloud is not a local change, but it is stored
     * above the sweep marker. Move the marker onto it only when it is the first row
     * after the marker: an earlier unswept row is a local session and must still go up.
     * Ids are AUTOINCREMENT, so a session saved after the pulled one lands above it
     * and stays unswept. Otherwise nothing moves and the next sweep re-sends the pulled
     * row, which the server collapses by its session id.
     */
    suspend fun skipPulledSession(cloudUserId: String, pulledId: Long) {
        val first = readingSessionDatabase.getSessionsAfterId(lastSweptId(cloudUserId), 1).singleOrNull()
        if (first?.id == pulledId) saveLastSweptId(cloudUserId, pulledId)
    }

    private suspend fun lastSweptId(cloudUserId: String): Long = syncCheckpointDatabase
        .getCheckpoint(SWEEP_DESTINATION_ID, cloudUserId)
        ?.cursor
        ?.toLongOrNull()
        ?: 0L

    private suspend fun saveLastSweptId(cloudUserId: String, id: Long) {
        syncCheckpointDatabase.saveCheckpoint(
            SyncCheckpoint(
                destinationId = SWEEP_DESTINATION_ID,
                remoteAccountId = cloudUserId,
                cursor = id.toString(),
                updatedAt = Clock.System.now().toString(),
            ),
        )
    }

    private val json = SyncJson

    private fun ReadingSessionEntity.toSyncOutboxEntry(cloudUserId: String): SyncOutboxEntry {
        val payload = toParrotCloudReadingSessionPayload()
        return SyncOutboxEntry.new(
            entityType = SyncOutboxEntry.ENTITY_TYPE_READING_SESSION,
            entityId = payload.sessionId,
            operation = SyncOutboxEntry.OPERATION_UPSERT,
            payload = json.encodeToString(payload),
            cloudUserId = cloudUserId,
        )
    }

    private companion object {
        // Not a real sync destination: reuses checkpoint storage as a durable
        // per-account sweep marker, mirroring the diagnostics destination id.
        const val SWEEP_DESTINATION_ID = "__reading_session_sweep__"
        const val SWEEP_CHUNK_SIZE = 500
    }
}

/**
 * The server rejects sessions with blank identity fields and a rejected outbox
 * entry retries forever, so degenerate local rows are never enqueued.
 */
private fun ReadingSessionEntity.hasSyncableIdentity(): Boolean {
    return bookUuid.isNotBlank() && bookTitle.isNotBlank() && bookType.isNotBlank()
}

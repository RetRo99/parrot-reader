package com.retro99.database.implementation.dao.sync

import com.retro99.database.api.sync.SyncCheckpoint
import com.retro99.database.implementation.DatabaseManager

internal class SyncCheckpointSqlDelightDao(
    private val databaseManager: DatabaseManager,
) {
    private val queries get() = databaseManager.getDatabase().syncCheckpointQueries

    suspend fun getCheckpoint(
        destinationId: String,
        remoteAccountId: String,
    ): SyncCheckpoint? {
        return databaseManager.read {
            syncCheckpointQueries
                .getCheckpoint(destinationId, remoteAccountId)
                .executeAsOneOrNull()
                ?.toCheckpoint()
        }
    }

    suspend fun saveCheckpoint(checkpoint: SyncCheckpoint) {
        databaseManager.write {
            queries.upsert(checkpoint)
        }
    }

    suspend fun clearAll() {
        databaseManager.write {
            queries.deleteAllCheckpoints()
        }
    }
}

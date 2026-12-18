package com.retro99.database.implementation.dao.sync

import com.retro99.database.api.sync.SyncOutboxEntry
import com.retro99.database.implementation.DatabaseManager
import kotlin.time.Instant

internal class SyncOutboxSqlDelightDao(
    private val databaseManager: DatabaseManager,
) {
    private val queries get() = databaseManager.getDatabase().syncOutboxQueries

    suspend fun enqueue(entry: SyncOutboxEntry) {
        databaseManager.write {
            queries.enqueue(entry)
        }
    }

    suspend fun bindUnassignedMutations(cloudUserId: String) {
        databaseManager.write {
            queries.bindUnassignedMutations(cloudUserId)
        }
    }

    suspend fun getPending(cloudUserId: String): List<SyncOutboxEntry> {
        return databaseManager.read {
            syncOutboxQueries.getPendingMutations(cloudUserId)
                .executeAsList()
                .map { mutation -> mutation.toEntry() }
        }
    }

    suspend fun getEligible(cloudUserId: String, now: String): List<SyncOutboxEntry> {
        return databaseManager.read {
            syncOutboxQueries.eligible(cloudUserId, Instant.parse(now))
                .map { mutation -> mutation.toEntry() }
        }
    }

    suspend fun getPendingIncludingUnassigned(cloudUserId: String): List<SyncOutboxEntry> = databaseManager.write {
        databaseManager.getDatabase().transactionWithResult {
            queries.collapsePreservedProgressConflicts()
            queries.getPendingIncludingUnassigned(cloudUserId).executeAsList().map { it.toEntry() }
        }
    }

    suspend fun getPreservedProgressConflicts(bookUuid: String): List<SyncOutboxEntry> = databaseManager.read {
        syncOutboxQueries.getPreservedProgressConflicts(bookUuid).executeAsList().map { it.toEntry() }
    }

    suspend fun renewMutationId(mutationId: String, newMutationId: String, lastError: String?) {
        databaseManager.write {
            queries.renewMutationId(newMutationId, lastError, mutationId)
        }
    }

    suspend fun updateBaseRevision(mutationId: String, baseRevision: Long) {
        databaseManager.write {
            queries.updateBaseRevision(baseRevision, mutationId)
        }
    }

    suspend fun rebaseQueuedProgressBaseRevision(cloudUserId: String, bookUuid: String, baseRevision: Long) {
        databaseManager.write {
            queries.rebaseQueuedProgressBaseRevision(baseRevision, cloudUserId, bookUuid, baseRevision)
        }
    }

    suspend fun markDispatched(mutationId: String) {
        databaseManager.write {
            queries.markMutationDispatched(mutationId)
        }
    }

    suspend fun markConflict(mutationId: String, error: String) {
        databaseManager.write {
            databaseManager.getDatabase().transaction {
                queries.markMutationConflict(error, mutationId)
                queries.collapsePreservedProgressConflicts()
            }
        }
    }

    suspend fun reopenPreservedNonProgressConflicts(cloudUserId: String, now: Instant) {
        databaseManager.write {
            queries.reopenPreserved(cloudUserId, now)
        }
    }

    suspend fun delete(mutationId: String) {
        databaseManager.write {
            queries.deleteMutation(mutationId)
        }
    }

    suspend fun deleteByEntityType(entityType: String) {
        databaseManager.write {
            queries.deleteMutationsByEntityType(entityType)
        }
    }

    suspend fun recordFailure(mutationId: String, nextAttemptAt: String, error: String) {
        databaseManager.write {
            queries.recordMutationFailure(nextAttemptAt, error, mutationId)
        }
    }

    suspend fun coalesce(entityType: String, entityId: String, entry: SyncOutboxEntry) {
        databaseManager.write {
            databaseManager.getDatabase().transaction {
                queries.deletePendingMutationsForEntity(
                    entry.cloudUserId,
                    entityType,
                    entityId,
                )
                queries.enqueue(entry)
            }
        }
    }

    suspend fun deleteAll() {
        databaseManager.write {
            queries.deleteAllMutations()
        }
    }
}

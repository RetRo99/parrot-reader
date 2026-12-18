package com.retro99.database.implementation.dao.sync

import com.retro99.database.api.sync.SyncOutboxDatabase
import com.retro99.database.api.sync.SyncOutboxEntry
import kotlin.time.Instant

internal class SyncOutboxDatabaseImpl(
    private val sqlDelightDao: SyncOutboxSqlDelightDao,
) : SyncOutboxDatabase {

    override suspend fun enqueue(entry: SyncOutboxEntry) {
        sqlDelightDao.enqueue(entry)
    }

    override suspend fun bindUnassignedMutations(cloudUserId: String) {
        sqlDelightDao.bindUnassignedMutations(cloudUserId)
    }

    override suspend fun getPending(cloudUserId: String): List<SyncOutboxEntry> {
        return sqlDelightDao.getPending(cloudUserId)
    }

    override suspend fun getPendingIncludingUnassigned(cloudUserId: String): List<SyncOutboxEntry> =
        sqlDelightDao.getPendingIncludingUnassigned(cloudUserId)

    override suspend fun getPreservedProgressConflicts(bookUuid: String): List<SyncOutboxEntry> =
        sqlDelightDao.getPreservedProgressConflicts(bookUuid)

    override suspend fun getEligible(
        cloudUserId: String,
        now: String,
    ): List<SyncOutboxEntry> {
        return sqlDelightDao.getEligible(cloudUserId, now)
    }

    override suspend fun renewMutationId(mutationId: String, newMutationId: String, lastError: String?) {
        sqlDelightDao.renewMutationId(mutationId, newMutationId, lastError)
    }

    override suspend fun updateBaseRevision(mutationId: String, baseRevision: Long) {
        sqlDelightDao.updateBaseRevision(mutationId, baseRevision)
    }

    override suspend fun rebaseQueuedProgressBaseRevision(cloudUserId: String, bookUuid: String, baseRevision: Long) {
        sqlDelightDao.rebaseQueuedProgressBaseRevision(cloudUserId, bookUuid, baseRevision)
    }

    override suspend fun markDispatched(mutationId: String) {
        sqlDelightDao.markDispatched(mutationId)
    }

    override suspend fun markConflict(mutationId: String, error: String) {
        sqlDelightDao.markConflict(mutationId, error)
    }

    override suspend fun reopenPreservedNonProgressConflicts(cloudUserId: String, now: Instant) {
        sqlDelightDao.reopenPreservedNonProgressConflicts(cloudUserId, now)
    }

    override suspend fun delete(mutationId: String) {
        sqlDelightDao.delete(mutationId)
    }

    override suspend fun deleteByEntityType(entityType: String) {
        sqlDelightDao.deleteByEntityType(entityType)
    }

    override suspend fun recordFailure(
        mutationId: String,
        nextAttemptAt: String,
        error: String,
    ) {
        sqlDelightDao.recordFailure(mutationId, nextAttemptAt, error)
    }

    override suspend fun coalesce(entityType: String, entityId: String, entry: SyncOutboxEntry) {
        sqlDelightDao.coalesce(entityType, entityId, entry)
    }

    override suspend fun clearAllData() {
        sqlDelightDao.deleteAll()
    }
}

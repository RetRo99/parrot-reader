package com.retro99.database.api.sync

/**
 * Ids of [entityType] rows already queued for [cloudUserId] or waiting for an account. A
 * backfill of rows Parrot Cloud never had skips them.
 */
suspend fun SyncOutboxDatabase.pendingIds(cloudUserId: String, entityType: String): Set<String> =
    getPendingIncludingUnassigned(cloudUserId)
        .filter { entry -> entry.entityType == entityType }
        .mapTo(mutableSetOf()) { entry -> entry.entityId }

/** Queues one row's upsert for [cloudUserId], with no base revision: the cloud never had it. */
suspend fun SyncOutboxDatabase.enqueueUpsert(
    entityType: String,
    entityId: String,
    payload: String,
    cloudUserId: String,
) = enqueue(
    SyncOutboxEntry.new(
        entityType = entityType,
        entityId = entityId,
        operation = SyncOutboxEntry.OPERATION_UPSERT,
        payload = payload,
        cloudUserId = cloudUserId,
    ),
)

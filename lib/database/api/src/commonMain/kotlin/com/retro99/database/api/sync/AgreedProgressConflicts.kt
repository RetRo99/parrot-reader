package com.retro99.database.api.sync

import com.retro99.database.api.books.PositionDatabase
import com.retro99.database.api.books.isSamePlace
import com.retro99.database.api.books.readingPlace

/**
 * A preserved reading-position conflict whose local and cloud positions are the same place is not a
 * conflict: nothing can be lost, so the row is deleted and the local position takes the cloud revision
 * (so its next write is not based on a stale one). Returns the entries still outstanding.
 */
suspend fun dropAgreedProgressConflicts(
    outbox: SyncOutboxDatabase,
    positions: PositionDatabase,
    entries: List<SyncOutboxEntry>,
): List<SyncOutboxEntry> = entries.filterNot { entry ->
    if (entry.entityType != SyncOutboxEntry.ENTITY_TYPE_READING_POSITION ||
        entry.state != SyncOutboxEntry.STATE_CONFLICT_PRESERVED
    ) return@filterNot false
    val local = positions.getPositionByBookUuid(entry.entityId) ?: return@filterNot false
    val cloud = positions.getRemotePositionByBookUuid(entry.entityId) ?: return@filterNot false
    if (!isSamePlace(local.readingPlace(), cloud.readingPlace())) return@filterNot false
    cloud.remoteRevision?.takeIf { it > (local.remoteRevision ?: Long.MIN_VALUE) }?.let {
        positions.updateRemoteRevision(entry.entityId, it, local.localGeneration)
    }
    outbox.delete(entry.mutationId)
    true
}


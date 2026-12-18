package com.retro99.database.api.links

import com.retro99.database.api.sync.SyncOutboxEntry
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * The `book_link` outbox entry Parrot Cloud's push reads. The payload's field names and order
 * are stored in queued rows: never change them.
 */
fun BookLinkEntity.toOutbox(
    removedMembers: List<String> = emptyList(),
    payload: String = buildJsonObject {
        put("link_id", linkId)
        put("members", JsonArray(members.map { member -> JsonPrimitive(member) }))
        put("deleted", deletedAt != null)
        put("removed_members", JsonArray(removedMembers.map { member -> JsonPrimitive(member) }))
    }.toString(),
): SyncOutboxEntry = SyncOutboxEntry.new(
    entityType = SyncOutboxEntry.ENTITY_TYPE_BOOK_LINK,
    entityId = linkId,
    operation = if (deletedAt != null) SyncOutboxEntry.OPERATION_DELETE else SyncOutboxEntry.OPERATION_UPSERT,
    payload = payload,
    baseRevision = remoteRevision,
)

/** The `book_link_decision` outbox entry; its payload is stored in queued rows as well. */
fun BookLinkDecisionEntity.toOutbox(): SyncOutboxEntry = SyncOutboxEntry.new(
    entityType = SyncOutboxEntry.ENTITY_TYPE_BOOK_LINK_DECISION,
    entityId = pairKey,
    operation = SyncOutboxEntry.OPERATION_UPSERT,
    payload = buildJsonObject {
        put("pair_key", pairKey)
        put("decision", decision)
        put("decided_at", decidedAt)
    }.toString(),
    baseRevision = remoteRevision,
)

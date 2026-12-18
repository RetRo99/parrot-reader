package com.retro99.database.api.sync

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * The library books a reading session or a book link decision names, read from its payload: `book_uuid`, or the `library:` members
 * of `pair_key`, lowercased. Empty for any other kind. A session's book may be a Dropbox or a server's own book, which has no library row.
 */
fun SyncOutboxEntry.refusalBookIds(): List<String> {
    val fields = runCatching { Json.parseToJsonElement(payload) as? JsonObject }.getOrNull() ?: return emptyList()
    fun text(key: String) = (fields[key] as? JsonPrimitive)?.contentOrNull
    return when (entityType) {
        SyncOutboxEntry.ENTITY_TYPE_READING_SESSION -> listOfNotNull(text("book_uuid")?.substringAfter(':'))
        SyncOutboxEntry.ENTITY_TYPE_BOOK_LINK_DECISION -> (text("pair_key") ?: entityId).split('|').filter { it.startsWith("library:") }.map { it.substringAfter(':') }
        else -> emptyList()
    }.map { it.lowercase() }
}

/**
 * Per library book id (lowercase), whether the queue's last library_book row for it is a delete (true) or an upsert (false), in one
 * pass. A delete with no upsert after it means deleted; an upsert after the last delete (a re-import) or with no delete means present.
 * An id with no library_book row is absent.
 */
fun List<SyncOutboxEntry>.libraryBookQueuedDeletes(): Map<String, Boolean> {
    val last = mutableMapOf<String, Boolean>()
    for (e in this) if (e.entityType == SyncOutboxEntry.ENTITY_TYPE_LIBRARY_BOOK) {
        when (e.operation) {
            SyncOutboxEntry.OPERATION_DELETE -> last[e.entityId.lowercase()] = true
            SyncOutboxEntry.OPERATION_UPSERT -> last[e.entityId.lowercase()] = false
        }
    }
    return last
}

/**
 * True for a reading session or link decision refusal whose every named library book is positively known deleted. The queue wins over
 * the library row: a queued delete with no upsert after it means deleted, a queued upsert after the last delete (or with no delete)
 * means present whatever the row says (a re-import on its way); with no queued row of the book, [isDeleted] (the library row) decides.
 * Such a refusal is kept, never deleted; it is only not shown as a warning while its books stay deleted. A book with no row
 * (Dropbox, a server's own book, a purged row) is not known deleted. Pass [queued] when asking for many entries of one queue.
 */
suspend fun SyncOutboxEntry.isRefusalOfDeletedBooks(
    queue: List<SyncOutboxEntry>,
    queued: Map<String, Boolean> = queue.libraryBookQueuedDeletes(),
    isDeleted: suspend (String) -> Boolean,
): Boolean {
    val ids = refusalBookIds()
    return ids.isNotEmpty() && ids.all { id -> queued[id] ?: isDeleted(id) }
}

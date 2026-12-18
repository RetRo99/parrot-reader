package com.retro99.server.parrotcloud

import com.retro99.server.api.LocalReadingPositionMutation
import com.retro99.server.api.isBookKey
import co.touchlab.kermit.Logger
import com.retro99.database.api.library.LibraryBooksDatabase
import com.retro99.database.api.sync.SyncOutboxDatabase
import com.retro99.database.api.sync.SyncOutboxEntry
import kotlinx.serialization.SerializationException
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private val progressOutboxLog = Logger.withTag("ParrotCloudProgressOutbox")

/** Parrot Cloud's answers that a book id names no book of this account. The server keeps its first answer per mutation id, so they are final. */
private val BOOK_GONE_REASONS = setOf("library_book_not_found", "invalid_library_book_id")

/**
 * Parrot Cloud's form of a queued reading place, or null when it can never be sent: an
 * unreadable payload, or a place saved with no library book id for a book not in the library.
 * I4: only library books sync. A book removed from this device keeps the id it was saved
 * with, which is its Parrot Cloud id; whether the cloud still has that book only the
 * server can say, so the place is sent and the server's answer settles it.
 */
internal suspend fun SyncOutboxEntry.cloudReadingPositionEntry(
    json: Json,
    libraryBooks: LibraryBooksDatabase,
): SyncOutboxEntry? {
    // A Dropbox book's place (marked by its book key) is never a library book's: keep it, or drop it
    // when its key is malformed or it holds no place, since the server would refuse it for good.
    dropboxMutationOrNull(json)?.let { dropbox ->
        // A chapter path is sent as a reference (DropboxPlaces.forPush), never empty, so it counts as a place here.
        val place = dropbox.position
        val sendable = dropbox.bookKey.isBookKey() &&
            (!place.locatorHref.isNullOrEmpty() || place.progression != null || place.totalProgression != null)
        return if (sendable) this else null
    }
    try {
        json.decodeFromString<ParrotCloudReadingPositionPayload>(payload)
        return this
    } catch (_: SerializationException) {
        // Local-source reader positions use the shared local mutation shape.
    }
    val local = try {
        json.decodeFromString<LocalReadingPositionMutation>(payload)
    } catch (_: SerializationException) {
        return null
    }
    val libraryBookId = local.position.libraryBookId
        ?: local.bookUuid.takeIf { libraryBooks.getLibraryBookById(it) != null }
        ?: return null
    return copy(payload = json.encodeToString(local.toParrotCloudReadingPositionPayload(libraryBookId)))
}

/**
 * One pass's reading places for Parrot Cloud. Every row the outbox counts as waiting is either
 * sent or dropped here, so the "changes waiting" count never shows a row no pass will send:
 * - a row that can never be sent is dropped, with a log line;
 * - each book's newest place is sent ([send]); older unsent ones are collapsed;
 * - a place of a book gone from this device that Parrot Cloud answers it has no such book for
 *   is dropped, with a log line. Any other answer leaves it to the engine (retry, conflict).
 */
internal suspend fun pushParrotCloudProgress(
    entries: List<SyncOutboxEntry>,
    outbox: SyncOutboxDatabase,
    libraryBooks: LibraryBooksDatabase,
    json: Json,
    send: suspend (List<SyncOutboxEntry>) -> Int,
): Int {
    if (entries.isEmpty()) return 0
    val resolvedEntries = mutableMapOf<String, SyncOutboxEntry>()
    val bookIdByMutationId = mutableMapOf<String, String>()
    val dropboxMutationIds = mutableSetOf<String>()
    val latestEntryByBookId = linkedMapOf<String, Pair<Long, String>>()
    entries.forEachIndexed { index, entry ->
        val cloudEntry = entry.cloudReadingPositionEntry(json, libraryBooks)
        if (cloudEntry == null) {
            // Per-entry isolation: a row that can never be sent must not block the batch or the count.
            progressOutboxLog.w { "Dropped reading place ${entry.mutationId} (${entry.entityId}): it can never be sent to Parrot Cloud" }
            outbox.delete(entry.mutationId)
            return@forEachIndexed
        }
        resolvedEntries[entry.mutationId] = cloudEntry
        val dropboxKey = cloudEntry.dropboxMutationOrNull(json)?.bookKey
        val bookId = dropboxKey ?: json.decodeFromString<ParrotCloudReadingPositionPayload>(cloudEntry.payload).libraryBookId
        if (dropboxKey != null) dropboxMutationIds += entry.mutationId
        bookIdByMutationId[entry.mutationId] = bookId
        val generation = entry.localGeneration.takeIf { it > 0L } ?: index.toLong()
        val current = latestEntryByBookId[bookId]
        if (current == null || generation >= current.first) {
            latestEntryByBookId[bookId] = generation to entry.mutationId
        }
    }
    val latestMutationIds = latestEntryByBookId.values.mapTo(mutableSetOf()) { (_, mutationId) -> mutationId }
    entries.filter { entry ->
        entry.state == SyncOutboxEntry.STATE_PENDING &&
            entry.mutationId in resolvedEntries &&
            entry.mutationId !in latestMutationIds
    }.forEach { entry -> outbox.delete(entry.mutationId) }

    // A dispatched mutation may have reached the server before the client
    // lost its response. Retry those IDs for idempotent reconciliation;
    // only collapse pending snapshots that have never been sent.
    val entriesToPush = entries.filter { entry ->
        entry.mutationId in resolvedEntries &&
            (entry.mutationId in latestMutationIds || entry.state == SyncOutboxEntry.STATE_DISPATCHED)
    }
    // A Dropbox place is no library book: it is never looked up there and never "gone".
    val goneFromDevice = entriesToPush.filter { entry ->
        entry.mutationId !in dropboxMutationIds &&
            libraryBooks.getLibraryBookById(bookIdByMutationId.getValue(entry.mutationId)) == null
    }
    val sent = send(entriesToPush.map { entry -> resolvedEntries.getValue(entry.mutationId) })
    goneFromDevice.forEach { entry ->
        val answered = outbox.getPending(entry.cloudUserId ?: "").firstOrNull { it.mutationId == entry.mutationId }
        if (answered != null && answered.lastError in BOOK_GONE_REASONS) {
            progressOutboxLog.w { "Dropped reading place ${entry.mutationId} (${entry.entityId}): Parrot Cloud has no such book (${answered.lastError})" }
            outbox.delete(entry.mutationId)
        }
    }
    return sent
}

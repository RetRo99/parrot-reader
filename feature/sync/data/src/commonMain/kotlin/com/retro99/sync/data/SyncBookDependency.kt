package com.retro99.sync.data

import com.retro99.database.api.sync.SyncOutboxDatabase
import com.retro99.database.api.sync.SyncOutboxEntry
import co.touchlab.kermit.Logger
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/** Parrot Cloud's answer to a mutation that names a library book it does not hold (yet). */
const val LIBRARY_BOOK_NOT_FOUND = "library_book_not_found"

/** `last_error` of a change sent again under a new id after [LIBRARY_BOOK_NOT_FOUND]: its next such refusal is final. */
const val LIBRARY_BOOK_RESENT = "library_book_resent"

/** `last_error` of a change refused for a missing book a second time, after it was sent again. It is parked at its next selection. */
const val LIBRARY_BOOK_STILL_NOT_FOUND = "library_book_still_not_found"

/** `last_error` of a change parked (conflict_preserved) because the book it names can never land on Parrot Cloud. */
const val BOOK_NEVER_LANDED = SyncOutboxEntry.PARKED_BOOK_NEVER_LANDED

/**
 * `last_error` of a change parked after Parrot Cloud refused it for a missing book a second time, though the book is known to it.
 * Unlike [BOOK_NEVER_LANDED] it is never revived: another try would only repeat the refusal.
 */
const val BOOK_REFUSED_AFTER_RESEND = SyncOutboxEntry.PARKED_BOOK_REFUSED_AFTER_RESEND

/** Where a library book stands on this device, for the pass that decides whether a change that names it can ever land. */
enum class BookStanding {
    /** No row (or a deleted one): the book is gone from this device. */
    GONE,

    /** On the device and Parrot Cloud has never accepted it. */
    NEVER_SENT,

    /** On the device and Parrot Cloud accepted it before (it has a remote revision). */
    SENT,
}

/**
 * The library book a queued mutation names, read from the one place its kind keeps it (docs/sync-book-dependency-plan.md),
 * or null when it names none or must not wait for one. Never a scan of the payload.
 */
fun interface BookReferences {
    suspend fun libraryBookOf(entry: SyncOutboxEntry): String?

    /** Where [libraryBookId] stands on this device. The default never says GONE or NEVER_SENT: nothing is parked for it. */
    suspend fun standingOf(libraryBookId: String): BookStanding = BookStanding.SENT

    /** The reading place on this device for [libraryBookId], as an outbox row to send, or null when there is none. */
    suspend fun placeToSend(libraryBookId: String, accountId: String): SyncOutboxEntry? = null
}

/** The kinds whose outbox row itself names the book: a reading place. The others are read from their rows by the destination. */
object PayloadBookReferences : BookReferences {
    override suspend fun libraryBookOf(entry: SyncOutboxEntry): String? =
        entry.placeLibraryBookId() ?: entry.entityId.takeIf { entry.entityType == SyncOutboxEntry.ENTITY_TYPE_PARKED_READING_POSITION }
}

/**
 * The book of a reading place: `library_book_id` in Parrot Cloud's payload, else (the local shape) the row's entity id, which
 * is the place's book uuid. A Dropbox place (it has a `book_key`) names no library book.
 */
fun SyncOutboxEntry.placeLibraryBookId(): String? {
    if (entityType != SyncOutboxEntry.ENTITY_TYPE_READING_POSITION || operation != SyncOutboxEntry.OPERATION_UPSERT) return null
    val fields = runCatching { Json.parseToJsonElement(payload) as? JsonObject }.getOrNull() ?: return null
    if ("book_key" in fields) return null
    return (fields["library_book_id"] as? JsonPrimitive)?.contentOrNull ?: entityId
}

private fun SyncOutboxEntry.isBookUpsert() =
    entityType == SyncOutboxEntry.ENTITY_TYPE_LIBRARY_BOOK && operation == SyncOutboxEntry.OPERATION_UPSERT

/** A book upsert that can still go: queued, or preserved but reopened by the next pass ([SyncOutboxEntry.reopensOnNextPass]). */
private fun SyncOutboxEntry.canStillGo() = isBookUpsert() && (state != SyncOutboxEntry.STATE_CONFLICT_PRESERVED || reopensOnNextPass())

/**
 * The ids of the books whose upsert is queued and can still go: pending or dispatched (backing off, cut off by the batch or
 * ready), or preserved and reopened by the next pass. A book that keeps failing holds its dependents as long as it is queued.
 */
fun List<SyncOutboxEntry>.holdingBookIds(): Set<String> =
    filter { it.canStillGo() }.mapTo(mutableSetOf()) { it.entityId.lowercase() }

/** True for a change parked because its book can never land: it is not waiting for anything. */
fun SyncOutboxEntry.isParkedForMissingBook(): Boolean =
    state == SyncOutboxEntry.STATE_CONFLICT_PRESERVED && (lastError == BOOK_NEVER_LANDED || lastError == BOOK_REFUSED_AFTER_RESEND)

/** The reason to record for a refusal: a change already sent again under a new id that is refused for the missing book again. */
internal fun SyncOutboxEntry.refusalReason(reason: String?): String? =
    if (lastError == LIBRARY_BOOK_RESENT && reason == LIBRARY_BOOK_NOT_FOUND) LIBRARY_BOOK_STILL_NOT_FOUND else reason

private val log = Logger.withTag("SyncBookDependency")

/**
 * The number of parked rows over which [ParkedCountWarning] warns (QA-BUG-1141). It is a warning level, not a cap: nothing is dropped. Each is a few hundred bytes and the outbox is read whole
 * on every pass; 500 is far above what a person reaches (a refused book parks only its own highlights and place, and it is final
 * after 3 reopens).
 */
internal const val PARKED_WARN_AT = 500

/**
 * Nothing parked is ever dropped here. A place marker is the only memory that the place on the device must be queued once its
 * book lands ([settleParked]); deleting one over the bound would lose that reading place for good. Markers stay bounded anyway:
 * there is one per book on the device, and [settleParked] removes the marker of a book that has left it. The user's own changes
 * (highlights, notes, pen strokes) are unsynced data. So the bound only warns, once when the count crosses it and again only
 * after it has fallen back under, not on every pass.
 */
internal class ParkedCountWarning(private val warn: (String) -> Unit = { log.w { it } }) {
    private var over = false

    fun check(queue: List<SyncOutboxEntry>) {
        val parked = queue.count { it.isParkedForMissingBook() }
        if (parked <= PARKED_WARN_AT) {
            over = false
        } else if (!over) {
            over = true
            warn("$parked parked rows kept, over the warning level of $PARKED_WARN_AT: place markers and the person's own changes are not dropped")
        }
    }
}

private val NOT_FOUND_REFUSALS = setOf(LIBRARY_BOOK_NOT_FOUND, LIBRARY_BOOK_STILL_NOT_FOUND)

/**
 * Removes a refusal for good (reopens used up) once its change is known to have landed or to be moot, so the "not synced" warning
 * clears (QA-BUG-1122, 1204). Only these go; every other final refusal stays and keeps the warning, because the change never synced:
 * - a library book upload refused as not found, while the book is now [BookStanding.SENT] by another path (a pull gave it a remote
 *   revision): the upload was moot. A later edit refused for another reason is not that, even for a sent book (the edit is lost);
 * - a library book upload of a book that is gone from the device with no other row of it queued (its tombstone was sent);
 * A final reading session or book link decision refusal is never removed: it is the person's own unsynced data, and its book can come
 * back (a re-import after a delete). It stays until sign-out; the "not synced" count skips it only while every book it names is known
 * deleted ([com.retro99.database.api.sync.isRefusalOfDeletedBooks], QA-BUG-1204).
 * The changes still queued for a gone book go with its refusal (they could only be sent, refused and parked again; [settleParked]
 * deletes the parked ones the same way). Sign-out needs nothing: it deletes every row. Returns [queue] as it is now.
 */
internal suspend fun SyncOutboxDatabase.dropSettledRefusals(queue: List<SyncOutboxEntry>, bookOf: BookReferences): List<SyncOutboxEntry> {
    if (queue.none { it.isFinalRefusal() }) return queue
    val goneBooks = mutableSetOf<String>()
    val settled = queue.filter { entry ->
        if (!entry.isFinalRefusal() || !entry.isBookUpsert()) return@filter false
        val book = entry.entityId.lowercase()
        when (bookOf.standingOf(book)) {
            BookStanding.SENT -> entry.lastError in NOT_FOUND_REFUSALS
            // Gone only with no other row of the book queued: a delete before it or an upsert after a delete (a re-import) means it is not.
            BookStanding.GONE -> queue.none { it !== entry && it.entityType == SyncOutboxEntry.ENTITY_TYPE_LIBRARY_BOOK && it.entityId.lowercase() == book }
                .also { if (it) goneBooks += book }
            BookStanding.NEVER_SENT -> false
        }
    }
    val orphans = queue.filter { it.entityType != SyncOutboxEntry.ENTITY_TYPE_LIBRARY_BOOK && bookOf.libraryBookOf(it)?.lowercase() in goneBooks }
    (settled + orphans).forEach { delete(it.mutationId) }
    return queue - (settled + orphans).toSet()
}

/** Why a change can never land, and the `last_error` it is parked with. */
internal class MissingBook(val reason: String, val marker: String = BOOK_NEVER_LANDED)

/**
 * Why [this], a queued change that names a library book, can never land; null when it still can. [queue] is the account's
 * rows in every state and queue order, [eligible] the ids of those that could be sent now.
 * - the book's delete is queued or sent and no upsert of it follows (an upsert queued after its delete must not go);
 * - the book is gone from this device (while its upload is queued, or once Parrot Cloud has refused the change for it);
 * - Parrot Cloud refused the change again after it was sent again once, or refused it while no upload of the
 *   book is queued and the book was never sent (nothing here can queue it: the codec that builds a book upsert is in feature/books/data).
 * A book whose upload was refused is not a reason while the next pass still reopens it ([SyncOutboxEntry.reopensOnNextPass]): it holds.
 * Once its reopens are used up ([SyncOutboxEntry.isFinalRefusal]) and Parrot Cloud has not got the book by another path, the change is parked.
 */
internal suspend fun SyncOutboxEntry.neverLandsBecause(
    queue: List<SyncOutboxEntry>,
    eligible: Set<String>,
    bookOf: BookReferences,
): MissingBook? {
    val book = bookOf.libraryBookOf(this)?.lowercase() ?: return null
    val rows = queue.withIndex().filter { (_, row) -> row.entityType == SyncOutboxEntry.ENTITY_TYPE_LIBRARY_BOOK && row.entityId.lowercase() == book }
    val lastDelete = rows.lastOrNull { it.value.operation == SyncOutboxEntry.OPERATION_DELETE }?.index
    val live = rows.filter { it.value.canStillGo() }
    if (lastDelete != null && live.none { it.index > lastDelete }) return MissingBook("the book was deleted")
    val refused = lastError == LIBRARY_BOOK_NOT_FOUND || lastError == LIBRARY_BOOK_STILL_NOT_FOUND
    val standing = bookOf.standingOf(book)
    return when {
        standing == BookStanding.GONE && (live.isNotEmpty() || refused) -> MissingBook("the book is no longer on this device")
        live.isNotEmpty() -> null
        lastError == LIBRARY_BOOK_STILL_NOT_FOUND -> MissingBook(
            "Parrot Cloud still has no such book after the change was sent again",
            if (standing == BookStanding.NEVER_SENT) BOOK_NEVER_LANDED else BOOK_REFUSED_AFTER_RESEND,
        )
        lastError == LIBRARY_BOOK_NOT_FOUND && standing == BookStanding.NEVER_SENT && mutationId in eligible ->
            MissingBook("Parrot Cloud has no such book, it was never sent and no upload of it is queued")
        // The book's upload was refused and used up its reopens: it will not come back by itself, so nothing waits for it.
        // Parrot Cloud having the book (a pull brought it) ends that: settleParked gives the change back.
        standing != BookStanding.SENT && rows.any { it.value.isBookUpsert() && it.value.isFinalRefusal() } ->
            MissingBook("the book's upload was refused for good")
        else -> null
    }
}

/**
 * Ends a change that can never land, in the state its kind already uses for a permanent refusal: a reading place is dropped
 * (the place stays in its table, ProgressSyncEngine's permanent rejection), the rest is preserved as a conflict
 * ([SyncOutboxDatabase.markConflict], as LibraryMutationSyncEngine does for a book refused for good) with the marker.
 * A dropped place leaves a [SyncOutboxEntry.ENTITY_TYPE_PARKED_READING_POSITION] row (once per book) so that the place on the
 * device is queued when the book lands; none when the change would only be refused again.
 */
internal suspend fun SyncOutboxDatabase.parkForMissingBook(entry: SyncOutboxEntry, book: String?, missing: MissingBook, queue: List<SyncOutboxEntry>) {
    log.w { "Parked ${entry.entityType} ${entry.mutationId} of book $book: ${missing.reason}" }
    if (entry.entityType != SyncOutboxEntry.ENTITY_TYPE_READING_POSITION) return markConflict(entry.mutationId, missing.marker)
    delete(entry.mutationId)
    val remembered = queue.any { it.entityType == SyncOutboxEntry.ENTITY_TYPE_PARKED_READING_POSITION && it.entityId == entry.entityId }
    if (missing.marker == BOOK_NEVER_LANDED && !remembered) {
        val marker = SyncOutboxEntry.new(
            SyncOutboxEntry.ENTITY_TYPE_PARKED_READING_POSITION, entry.entityId, SyncOutboxEntry.OPERATION_UPSERT, "{}", cloudUserId = entry.cloudUserId,
        )
        enqueue(marker)
        markConflict(marker.mutationId, BOOK_NEVER_LANDED)
    }
}

/**
 * What a pass does with the changes parked for a missing book, before it selects (docs/sync-book-dependency-plan.md, round 3):
 * - a book that is gone from the device with nothing of it left in the queue (its tombstone was sent) takes its parked changes with it;
 * - a book that Parrot Cloud has now (it has a remote revision: its upload was accepted or it came by a pull) and that is not being
 *   deleted gives them back: a saved item or pen stroke goes pending under a new id ([SyncOutboxDatabase.renewMutationId]), and a
 *   dropped reading place is queued again from the place on the device, once, when there is one.
 * With [confirmedBookIds], only renew changes for those books that were refused after a resend.
 * Returns [queue] as it is now.
 */
@OptIn(ExperimentalUuidApi::class)
internal suspend fun SyncOutboxDatabase.settleParked(
    queue: List<SyncOutboxEntry>,
    accountId: String,
    bookOf: BookReferences,
    confirmedBookIds: Set<String>? = null,
): List<SyncOutboxEntry> {
    if (queue.none { it.isParkedForMissingBook() }) return queue
    val result = queue.toMutableList()
    for (entry in queue.filter { it.isParkedForMissingBook() }) {
        val book = bookOf.libraryBookOf(entry)?.lowercase()
        val confirmed = confirmedBookIds != null && book in confirmedBookIds
        if (confirmedBookIds != null && (!confirmed || entry.lastError != BOOK_REFUSED_AFTER_RESEND)) continue
        val standing = book?.let { bookOf.standingOf(it) }
        val bookQueued = queue.any { it.entityType == SyncOutboxEntry.ENTITY_TYPE_LIBRARY_BOOK && it.entityId.lowercase() == book }
        val gone = book == null || (standing == BookStanding.GONE && !bookQueued)
        val revive = !gone && (entry.lastError == BOOK_NEVER_LANDED || confirmed) && standing == BookStanding.SENT &&
            entry.copy(state = SyncOutboxEntry.STATE_PENDING, lastError = null).neverLandsBecause(queue, emptySet(), bookOf) == null
        if (!revive && (!gone || confirmedBookIds != null)) continue
        if (gone || entry.entityType == SyncOutboxEntry.ENTITY_TYPE_PARKED_READING_POSITION) {
            delete(entry.mutationId)
            result.remove(entry)
            if (revive) bookOf.placeToSend(book!!, accountId)?.let { place -> enqueue(place); result += place }
        } else {
            val fresh = Uuid.random().toString()
            renewMutationId(entry.mutationId, fresh, null)
            result[result.indexOf(entry)] = entry.copy(mutationId = fresh, state = SyncOutboxEntry.STATE_PENDING, lastError = null)
        }
    }
    return result
}

/**
 * One batch of at most [max] entries from [this], which is in queue order: the book rows first (their relative order is
 * kept, so a delete of a book never trades places with an upsert of it), then the rest in queue order. An entry that names
 * a book in [holding] waits unless that book's upsert is in this batch; held entries are left out before the batch is cut,
 * so they never take the place of other kinds.
 */
internal suspend fun List<SyncOutboxEntry>.readyForBatch(
    max: Int,
    holding: Set<String>,
    bookOf: BookReferences,
): List<SyncOutboxEntry> {
    val (books, others) = partition { it.entityType == SyncOutboxEntry.ENTITY_TYPE_LIBRARY_BOOK }
    val inBatch = books.take(max).filter { it.isBookUpsert() }.mapTo(mutableSetOf()) { it.entityId.lowercase() }
    val ready = others.filter { entry ->
        val book = bookOf.libraryBookOf(entry)?.lowercase()
        book == null || book !in holding || book in inBatch
    }
    return (books + ready).take(max)
}

/**
 * Parrot Cloud keeps its first answer per mutation id and replays it, so a mutation it refused as [LIBRARY_BOOK_NOT_FOUND]
 * can never succeed under that id, however often it is sent. Each such entry is given a new id in one statement
 * ([SyncOutboxDatabase.renewMutationId]): its place in the queue, attempt count and retry time stay, and its last error becomes
 * [LIBRARY_BOOK_RESENT], so a second refusal for the same book is recognised and the change is parked instead of sent again.
 */
@OptIn(ExperimentalUuidApi::class)
internal suspend fun SyncOutboxDatabase.renewRefusedForMissingBook(entries: List<SyncOutboxEntry>): List<SyncOutboxEntry> =
    entries.map { entry ->
        if (entry.lastError != LIBRARY_BOOK_NOT_FOUND) return@map entry
        val fresh = Uuid.random().toString()
        renewMutationId(entry.mutationId, fresh, LIBRARY_BOOK_RESENT)
        entry.copy(mutationId = fresh, state = SyncOutboxEntry.STATE_PENDING, lastError = LIBRARY_BOOK_RESENT)
    }

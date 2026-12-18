package com.retro99.cloudaccount.data

import com.retro99.cloudaccount.domain.CloudBookStorage
import com.retro99.cloudaccount.domain.CloudPendingChangesRepository
import com.retro99.cloudaccount.domain.CloudPendingChanges
import com.retro99.cloudaccount.domain.CloudPendingChangeKind
import com.retro99.database.api.books.PositionDatabase
import com.retro99.database.api.reader.ReaderSettingsDatabase
import com.retro99.database.api.saved.SavedItemsDatabase
import com.retro99.database.api.pen.PenStrokeSyncDatabase
import com.retro99.database.api.sync.dropAgreedProgressConflicts
import com.retro99.database.api.library.LibraryBooksDatabase
import com.retro99.database.api.cloudfiles.CloudFileTransferEntity
import com.retro99.database.api.cloudfiles.CloudFilesDatabase
import com.retro99.database.api.statistics.ReadingSessionDatabase
import com.retro99.database.api.sync.SyncCheckpointDatabase
import com.retro99.database.api.sync.SyncOutboxDatabase
import com.retro99.database.api.sync.SyncOutboxEntry
import com.retro99.database.api.sync.isRefusalOfDeletedBooks
import com.retro99.database.api.sync.libraryBookQueuedDeletes
import com.retro99.books.domain.PREPARED_AUDIO_MEDIA_TYPE
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single
import kotlin.time.Clock
import kotlin.time.Instant

@Single(binds = [CloudPendingChangesRepository::class])
class CloudPendingChangesDataRepository(
    @Provided private val database: SyncOutboxDatabase,
    @Provided private val positions: PositionDatabase,
    @Provided private val libraryBooks: LibraryBooksDatabase,
    @Provided private val files: CloudFilesDatabase,
    @Provided private val sessions: ReadingSessionDatabase,
    @Provided private val checkpoints: SyncCheckpointDatabase,
    @Provided private val bookStorage: CloudBookStorage,
    @Provided private val penStrokes: PenStrokeSyncDatabase,
    @Provided private val savedItems: SavedItemsDatabase,
    @Provided private val readerSettings: ReaderSettingsDatabase,
) : CloudPendingChangesRepository {
    override suspend fun get(cloudUserId: String): CloudPendingChanges {
        // Looking at the notice settles what is not a conflict (same place on both sides).
        val entries = dropAgreedProgressConflicts(database, positions, database.getPendingIncludingUnassigned(cloudUserId))
        val mutations = entries
            .filter { it.isUploadableCloudMutation() }
            .mapNotNull { entry -> entry.entityType.pendingChangeKind()?.let { it to entry } }
            .groupingBy { it.first }
            .eachCount()
        val conflicts = preservedConflictCounts(entries)
        val conflictBookTitles = preservedReadingPositionBookTitles(entries) { id ->
            libraryBooks.getLibraryBookById(id)?.title
        }
        val allTransfers = files.getTransfers("parrot-cloud", listOf("pending", "transferring", "verifying", "finalizing", "failed"))
        val transfers = allTransfers.waitingUploadCounts(bookStorage.enabled.value)
        // Reading history is swept into the outbox only when sync starts. Count it
        // without enqueueing anything or changing the sweep checkpoint.
        var lastId = checkpoints.getCheckpoint("__reading_session_sweep__", cloudUserId)?.cursor?.toLongOrNull() ?: 0L
        var unswept = 0
        while (true) {
            val batch = sessions.getSessionsAfterId(lastId, 500)
            if (batch.isEmpty()) break
            unswept += batch.count { it.bookUuid.isNotBlank() && it.bookTitle.isNotBlank() && it.bookType.isNotBlank() }
            lastId = batch.last().id
        }
        val now = Clock.System.now()
        val notLost = notLostOnSignOut(entries)
        val queuedAgain = entries
            .filter { it.isUploadableCloudMutation() && it.mutationId in notLost }
            .mapNotNull { it.entityType.pendingChangeKind() }
            .groupingBy { it }
            .eachCount()
        val uploadable = mutations.toMutableMap()
        dueReopenCounts(entries, now).forEach { (kind, count) -> uploadable[kind] = (uploadable[kind] ?: 0) + count }
        transfers.forEach { (kind, count) -> uploadable[kind] = (uploadable[kind] ?: 0) + count }
        uploadable[CloudPendingChangeKind.READING_HISTORY] =
            (uploadable[CloudPendingChangeKind.READING_HISTORY] ?: 0) + unswept
        return CloudPendingChanges(
            uploadableByKind = uploadable,
            conflictsByKind = conflicts,
            conflictBookTitles = conflictBookTitles,
            failedUploadCount = allTransfers.failedUploadCount(bookStorage.enabled.value),
            localOnlyInkCount = penStrokes.refusedCount(),
            refusedForGoodCount = refusedForGoodCount(entries) { id -> libraryBooks.getLibraryBookById(id)?.deletedAt != null },
            parkedByKind = parkedCloudChangeCounts(entries, now, notLost),
            queuedAgainByKind = queuedAgain,
        )
    }

    /**
     * Queued or preserved saved_item and reader_settings rows that sign-out deletes but the sweep after sign-in sends again, or that have
     * nothing left to send: the item or setting Parrot Cloud never had (remote revision null, not removed), swept by
     * SavedItem.sq getUnsyncedSavedItems and ParrotCloudReaderSettingsSync.enqueueUnsynced; neither table is cleared by sign-out.
     * A row whose item or setting is gone has nothing to send either (preparePush drops it).
     */
    private suspend fun notLostOnSignOut(entries: List<SyncOutboxEntry>): Set<String> {
        val preserved = entries.filter { it.state == SyncOutboxEntry.STATE_CONFLICT_PRESERVED || it.isUploadableCloudMutation() }
        val settings = if (preserved.any { it.entityType == SyncOutboxEntry.ENTITY_TYPE_READER_SETTINGS }) {
            readerSettings.getAll().associateBy { it.key }
        } else {
            emptyMap()
        }
        return preserved.filter { entry ->
            when (entry.entityType) {
                SyncOutboxEntry.ENTITY_TYPE_SAVED_ITEM ->
                    savedItems.get(entry.entityId).let { it == null || !changeLostOnSignOut(it.remoteRevision, it.deletedAt) }
                SyncOutboxEntry.ENTITY_TYPE_READER_SETTINGS ->
                    settings[entry.entityId].let { it == null || !changeLostOnSignOut(it.remoteRevision, it.deletedAt) }
                else -> false
            }
        }.mapTo(mutableSetOf()) { it.mutationId }
    }
}

/**
 * Book uploads that failed for good, so the sync card can say so instead of counting them as waiting (QA-BUG-0295).
 * Prepared audio is left out: it is retried from its chapter row, and the card says "open the book".
 */
internal fun List<CloudFileTransferEntity>.failedUploadCount(bookStorageEnabled: Boolean): Int =
    if (bookStorageEnabled) count { it.direction == "upload" && it.state == "failed" && !it.mediaType.equals(PREPARED_AUDIO_MEDIA_TYPE, true) } else 0

/**
 * Uploads still to go, by kind. A failed upload is not waiting: nothing retries it by itself
 * (the book or chapter row says it failed, with Retry), so counting it kept "1 change waiting" forever (QA-BUG-0295).
 * With book storage off nothing is waiting: Parrot Cloud takes no files, so Sync now cannot clear them.
 */
internal fun List<CloudFileTransferEntity>.waitingUploadCounts(bookStorageEnabled: Boolean): Map<CloudPendingChangeKind, Int> =
    // Sync-only mode keeps the rows but sends none of them (QA-BUG-0234).
    filter { bookStorageEnabled && it.direction == "upload" }
        .filterNot { it.state == "failed" }
        .groupingBy { if (it.mediaType.equals(PREPARED_AUDIO_MEDIA_TYPE, true)) CloudPendingChangeKind.PREPARED_AUDIO else CloudPendingChangeKind.BOOKS }
        .eachCount()

/**
 * Rows Parrot Cloud refused for good (reopens used up): the book or history stays on this phone only, so the card must not say "All synced".
 * A final reading session or link decision refusal is not counted while every library book it names is known deleted ([isDeleted], or its
 * delete is queued with no upsert after it). The row is kept, not deleted: if the book comes back (a re-import) it is counted again
 * (QA-BUG-1204). A book with no library row (Dropbox, a server's own book) is counted.
 */
internal suspend fun refusedForGoodCount(entries: List<SyncOutboxEntry>, isDeleted: suspend (String) -> Boolean = { false }): Int {
    val queued = entries.libraryBookQueuedDeletes()
    val rowSays = mutableMapOf<String, Boolean>() // one library lookup per book id
    suspend fun deleted(id: String) = rowSays.getOrPut(id) { isDeleted(id) }
    return entries.count { isCloudMutation(it.entityType) && it.isFinalRefusal() && !it.isRefusalOfDeletedBooks(entries, queued, ::deleted) }
}

/**
 * Preserved cloud changes by kind that sign-out deletes and no pass after sign-in would send again (QA-BUG-1140, 1170): parked for
 * a missing book, finally refused, or a reopen kind whose reopen is not due. A due
 * reopen row is not lost but waiting (a row with no user too: every pass binds it to the account first): [dueReopenCounts]; "Sign out anyway" without a sync, an Offline or a Failed sync would lose it.
 * [notLost] holds the mutation ids whose local data the sweep after sign-in queues again (see the repository). A preserved reading
 * position is a conflict the person settles, counted on its own. A parked pen stroke upload is not counted: the stroke row
 * survives sign-out and the next pass queues it again; a refused one is counted as local-only ink.
 */
internal fun parkedCloudChangeCounts(
    entries: List<SyncOutboxEntry>,
    now: Instant = Clock.System.now(),
    notLost: Set<String> = emptySet(),
): Map<CloudPendingChangeKind, Int> = entries
    .filter {
        isCloudMutation(it.entityType) && it.entityType != SyncOutboxEntry.ENTITY_TYPE_READING_POSITION &&
            it.state == SyncOutboxEntry.STATE_CONFLICT_PRESERVED && it.mutationId !in notLost &&
            !it.isDueReopen(now)
    }
    .mapNotNull { it.entityType.pendingChangeKind() }
    .groupingBy { it }
    .eachCount()

/**
 * Preserved rows the next sync reopens and sends, by kind: waiting like a queued row, never lost. A row with no user counts
 * too: every pass binds NULL-user rows to the account (bindUnassignedMutations) before the adapter reopens due rows.
 */
internal fun dueReopenCounts(entries: List<SyncOutboxEntry>, now: Instant): Map<CloudPendingChangeKind, Int> = entries
    .filter { it.isDueReopen(now) }
    .mapNotNull { it.entityType.pendingChangeKind() }
    .groupingBy { it }
    .eachCount()

// A parked row is never reopened (reopensOnNextPass), so reopenDueAt alone says waiting.
private fun SyncOutboxEntry.isDueReopen(now: Instant): Boolean = reopenDueAt(now)

/** A saved item or setting that Parrot Cloud had, or that was removed, is not swept again after sign-in: its preserved change is lost. */
internal fun changeLostOnSignOut(remoteRevision: Long?, deletedAt: String?): Boolean = remoteRevision != null || deletedAt != null

internal fun SyncOutboxEntry.isUploadableCloudMutation(): Boolean =
    isCloudMutation(entityType) && state in setOf(SyncOutboxEntry.STATE_PENDING, SyncOutboxEntry.STATE_DISPATCHED)

internal fun preservedReadingPositionBookIds(entries: List<SyncOutboxEntry>): List<String> = entries
    .asSequence()
    .filter {
        it.entityType == SyncOutboxEntry.ENTITY_TYPE_READING_POSITION &&
            it.state == SyncOutboxEntry.STATE_CONFLICT_PRESERVED
    }
    .map { it.entityId }
    .distinct()
    .toList()

internal suspend fun preservedReadingPositionBookTitles(
    entries: List<SyncOutboxEntry>,
    titleForBook: suspend (String) -> String?,
): List<String> = buildList {
    preservedReadingPositionBookIds(entries).forEach { id -> titleForBook(id)?.let(::add) }
}

/**
 * Conflicts the person must settle: reading positions, one per book (a book piles up rejected rows).
 * Other kinds kept as conflicts have no choice to offer, and the line names reading positions only.
 */
internal fun preservedConflictCounts(entries: List<SyncOutboxEntry>): Map<CloudPendingChangeKind, Int> {
    val books = preservedReadingPositionBookIds(entries).size
    return if (books == 0) emptyMap() else mapOf(CloudPendingChangeKind.READING_POSITIONS to books)
}

internal fun String.pendingChangeKind(): CloudPendingChangeKind? = when (this) {
    SyncOutboxEntry.ENTITY_TYPE_LIBRARY_BOOK,
    SyncOutboxEntry.ENTITY_TYPE_BOOK_LINK,
    SyncOutboxEntry.ENTITY_TYPE_BOOK_LINK_DECISION,
    -> CloudPendingChangeKind.BOOKS
    SyncOutboxEntry.ENTITY_TYPE_READING_POSITION -> CloudPendingChangeKind.READING_POSITIONS
    SyncOutboxEntry.ENTITY_TYPE_READING_SESSION -> CloudPendingChangeKind.READING_HISTORY
    SyncOutboxEntry.ENTITY_TYPE_READER_SETTINGS -> CloudPendingChangeKind.SETTINGS
    SyncOutboxEntry.ENTITY_TYPE_SAVED_ITEM -> CloudPendingChangeKind.SAVED_ITEMS
    else -> null
}

internal fun isCloudMutation(entityType: String): Boolean = entityType in setOf(
    SyncOutboxEntry.ENTITY_TYPE_READING_POSITION,
    SyncOutboxEntry.ENTITY_TYPE_LIBRARY_BOOK,
    SyncOutboxEntry.ENTITY_TYPE_READING_SESSION,
    SyncOutboxEntry.ENTITY_TYPE_BOOK_LINK,
    SyncOutboxEntry.ENTITY_TYPE_BOOK_LINK_DECISION,
    SyncOutboxEntry.ENTITY_TYPE_READER_SETTINGS,
    SyncOutboxEntry.ENTITY_TYPE_SAVED_ITEM,
)

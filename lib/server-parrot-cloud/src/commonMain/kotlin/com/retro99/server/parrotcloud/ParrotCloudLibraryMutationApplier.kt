package com.retro99.server.parrotcloud

import com.retro99.server.api.SyncJson
import com.retro99.database.api.sync.SyncOutboxEntry
import com.retro99.sync.data.LibraryMutationApplier
import com.retro99.sync.data.LibraryBookSyncApplier
import com.retro99.sync.data.SyncLibraryBookSnapshot
import com.retro99.sync.domain.SyncMutationResponse
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

/**
 * Applies Parrot library-mutation responses to shared local state.
 * The shared library-mutation engine owns outbox state transitions and retry decisions.
 */
@Single
class ParrotCloudLibraryMutationApplier(
    @Provided private val libraryBookSyncApplier: LibraryBookSyncApplier,
    private val bookLinkSync: ParrotCloudBookLinkSync,
    private val readerSettingsSync: ParrotCloudReaderSettingsSync,
    private val savedItemSync: ParrotCloudSavedItemSync,
    private val prepareActivitySync: ParrotCloudPrepareActivitySync,
    private val shelvesSync: ParrotCloudShelvesSync,
    private val bookOverrideSync: ParrotCloudBookOverrideSync,
    private val penStrokeSync: ParrotCloudPenStrokeSync,
) : LibraryMutationApplier {
    private val json = SyncJson

    override suspend fun onAccepted(
        entry: SyncOutboxEntry,
        response: SyncMutationResponse,
    ) {
        if (entry.entityType == SyncOutboxEntry.ENTITY_TYPE_READER_SETTINGS) {
            readerSettingsSync.onAccepted(entry, response)
            return
        }
        // Reading sessions are append-only ledger rows: acceptance needs no
        // local metadata update, the outbox entry is simply acknowledged.
        if (entry.entityType == SyncOutboxEntry.ENTITY_TYPE_READING_SESSION) return
        if (entry.entityType in BOOK_LINK_ENTITY_TYPES) {
            bookLinkSync.onAccepted(entry, response)
            return
        }
        if (entry.entityType == SyncOutboxEntry.ENTITY_TYPE_SAVED_ITEM) {
            savedItemSync.onAccepted(entry, response)
            return
        }
        if (entry.entityType == SyncOutboxEntry.ENTITY_TYPE_PREPARE_ACTIVITY) {
            prepareActivitySync.onAccepted(entry, response)
            return
        }
        if (entry.entityType in SyncOutboxEntry.SHELF_ENTITY_TYPES) {
            shelvesSync.onAccepted(entry, response)
            return
        }
        if (entry.entityType == SyncOutboxEntry.ENTITY_TYPE_BOOK_OVERRIDE) {
            bookOverrideSync.onAccepted(entry, response)
            return
        }
        if (entry.entityType == SyncOutboxEntry.ENTITY_TYPE_PEN_STROKE) {
            penStrokeSync.onAccepted(entry, response)
            return
        }
        val payload = json.decodeFromString<ParrotCloudBookPayload>(entry.payload)
        libraryBookSyncApplier.applyAccepted(
            entry = entry,
            response = response,
            snapshot = payload.toSyncLibraryBookSnapshot(response.revision),
        )
    }

    override suspend fun onConflict(
        entry: SyncOutboxEntry,
        response: SyncMutationResponse,
    ) {
        if (entry.entityType == SyncOutboxEntry.ENTITY_TYPE_READER_SETTINGS) {
            readerSettingsSync.onConflict(entry, response)
            return
        }
        if (entry.entityType == SyncOutboxEntry.ENTITY_TYPE_READING_SESSION) return
        if (entry.entityType in BOOK_LINK_ENTITY_TYPES) {
            bookLinkSync.onConflict(entry, response)
            return
        }
        if (entry.entityType == SyncOutboxEntry.ENTITY_TYPE_SAVED_ITEM) {
            savedItemSync.onConflict(response)
            return
        }
        if (entry.entityType in SyncOutboxEntry.SHELF_ENTITY_TYPES) {
            shelvesSync.onConflict(entry, response)
            return
        }
        if (entry.entityType == SyncOutboxEntry.ENTITY_TYPE_BOOK_OVERRIDE) {
            bookOverrideSync.onConflict(response)
            return
        }
        if (entry.entityType == SyncOutboxEntry.ENTITY_TYPE_PEN_STROKE) {
            penStrokeSync.onConflict(response)
            return
        }
        if (entry.entityType == SyncOutboxEntry.ENTITY_TYPE_PREPARE_ACTIVITY) {
            prepareActivitySync.onConflict(entry, response)
            return
        }
        response.payload?.let { payload ->
            val book = json.decodeFromString<ParrotCloudBookPayload>(payload)
            libraryBookSyncApplier.applyServerAnswer(
                book.toSyncLibraryBookSnapshot(response.revision),
                // A stale edit that will not revive the book is dropped: a server deletion lands now, not at the next pull.
                // Only a deletion: a live row never clears a deletion made on this phone.
                honourDeletion = entry.entityType == SyncOutboxEntry.ENTITY_TYPE_LIBRARY_BOOK && !mayRevive(entry) &&
                    book.deletedAt != null,
            )
        }
    }

    override suspend fun revivalBase(
        entry: SyncOutboxEntry,
        response: SyncMutationResponse,
    ): Long? {
        if (entry.entityType != SyncOutboxEntry.ENTITY_TYPE_LIBRARY_BOOK) return null
        if (!mayRevive(entry)) return null
        val book = response.payload?.let { json.decodeFromString<ParrotCloudBookPayload>(it) } ?: return null
        if (book.deletedAt == null) return null
        return response.revision ?: book.remoteRevision
    }

    // Unmarked deployed rows cannot distinguish a user import from an old automatic repair.
    private fun mayRevive(entry: SyncOutboxEntry): Boolean =
        revivalIntent(entry.payload) ?: (entry.baseRevision == null)

    private fun revivalIntent(payload: String): Boolean? = try {
        json.parseToJsonElement(payload).jsonObject["revive"]?.jsonPrimitive?.booleanOrNull
    } catch (_: Exception) {
        null
    }

    override fun discardsConflict(entry: SyncOutboxEntry): Boolean =
        entry.entityType == SyncOutboxEntry.ENTITY_TYPE_BOOK_LINK ||
            entry.entityType == SyncOutboxEntry.ENTITY_TYPE_READER_SETTINGS ||
            // Import or automatic creation can meet a book Parrot Cloud already has.
            // A conflicting explicit revival is handled by revivalBase first.
            entry.entityType == SyncOutboxEntry.ENTITY_TYPE_LIBRARY_BOOK ||
            // The newer server version was applied locally; there is nothing left to send.
            entry.entityType == SyncOutboxEntry.ENTITY_TYPE_SAVED_ITEM ||
            // Each activity row has one writer; the server kept a newer write of this device.
            entry.entityType == SyncOutboxEntry.ENTITY_TYPE_PREPARE_ACTIVITY ||
            entry.entityType in SyncOutboxEntry.SHELF_ENTITY_TYPES ||
            entry.entityType == SyncOutboxEntry.ENTITY_TYPE_BOOK_OVERRIDE ||
            // A stroke never changes: the server kept its copy (or a tombstone, applied here).
            entry.entityType == SyncOutboxEntry.ENTITY_TYPE_PEN_STROKE

    override suspend fun onDuplicate(
        entry: SyncOutboxEntry,
        response: SyncMutationResponse,
    ) {
        val payload = response.payload ?: return
        val book = json.decodeFromString<ParrotCloudBookPayload>(payload)
        libraryBookSyncApplier.applyServerAnswer(book.toSyncLibraryBookSnapshot(book.remoteRevision))
    }

    private companion object {
        val BOOK_LINK_ENTITY_TYPES = setOf(
            SyncOutboxEntry.ENTITY_TYPE_BOOK_LINK,
            SyncOutboxEntry.ENTITY_TYPE_BOOK_LINK_DECISION,
        )
    }
}

internal fun ParrotCloudBookPayload.toSyncLibraryBookSnapshot(
    revision: Long?,
): SyncLibraryBookSnapshot {
    return SyncLibraryBookSnapshot(
        libraryBookId = libraryBookId,
        sourceContentHash = sourceContentHash,
        sourceContentHashAlgorithm = sourceContentHashAlgorithm,
        title = title,
        author = author,
        format = format,
        remoteRevision = revision ?: remoteRevision,
        metadataJson = metadataJson,
        deletedAt = deletedAt,
    )
}

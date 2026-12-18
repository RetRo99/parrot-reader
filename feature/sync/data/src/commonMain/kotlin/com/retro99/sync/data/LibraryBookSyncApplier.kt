package com.retro99.sync.data

import com.retro99.database.api.library.LibraryBookEntity
import com.retro99.database.api.library.LibraryBooksDatabase
import com.retro99.database.api.sync.SyncOutboxEntry
import com.retro99.sync.domain.SyncMutationResponse
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single
import kotlin.time.Clock

/**
 * Applies normalized library-book changes without knowing a backend wire
 * format. Payload decoding remains with the destination transport adapter.
 */
@Single
class LibraryBookSyncApplier(
    @Provided private val libraryBooksDatabase: LibraryBooksDatabase,
) {
    /**
     * Saves a book as the server has it, by its id. Fields only this device knows
     * (cover, description, when it was added and opened) are kept. A new book has no
     * device file until one is downloaded. A book Parrot Cloud holds deleted is marked
     * deleted here (never created); one it holds alive again loses the mark.
     */
    suspend fun applyRemote(snapshot: SyncLibraryBookSnapshot) = save(snapshot, honourDeletion = true)

    /**
     * The server's answer to this device's own upsert (a conflict or a duplicate): saved like
     * [applyRemote], but a book the person just imported is never marked deleted by it, unless
     * [honourDeletion] says the dropped upsert had no such intent.
     */
    suspend fun applyServerAnswer(snapshot: SyncLibraryBookSnapshot, honourDeletion: Boolean = false) =
        save(snapshot, honourDeletion)

    private suspend fun save(snapshot: SyncLibraryBookSnapshot, honourDeletion: Boolean) {
        val existing = libraryBooksDatabase.getLibraryBookById(snapshot.libraryBookId)
        // Never bring a deleted book back from the server's copy.
        if (existing == null && snapshot.deletedAt != null) return
        val deletedAt = if (honourDeletion) snapshot.deletedAt else existing?.deletedAt
        val book = existing?.copy(
            title = snapshot.title,
            author = snapshot.author,
            sourceContentHash = snapshot.sourceContentHash ?: existing.sourceContentHash,
            sourceContentHashAlgorithm = snapshot.sourceContentHashAlgorithm
                ?: existing.sourceContentHashAlgorithm,
            remoteRevision = snapshot.remoteRevision,
            metadataJson = snapshot.metadataJson ?: existing.metadataJson,
            deletedAt = deletedAt,
        ) ?: LibraryBookEntity(
            libraryBookId = snapshot.libraryBookId,
            title = snapshot.title,
            author = snapshot.author,
            sourceContentHash = snapshot.sourceContentHash,
            sourceContentHashAlgorithm = snapshot.sourceContentHashAlgorithm,
            addedAt = Clock.System.now().toString(),
            remoteRevision = snapshot.remoteRevision,
            metadataJson = snapshot.metadataJson,
        )
        libraryBooksDatabase.upsertLibraryBook(book)
    }

    /** Records the server revision of a book this device pushed. */
    suspend fun applyAccepted(
        entry: SyncOutboxEntry,
        response: SyncMutationResponse,
        snapshot: SyncLibraryBookSnapshot,
    ) {
        // A book deleted from this device while its upsert was in flight stays deleted.
        val existing = libraryBooksDatabase.getLibraryBookById(entry.entityId) ?: return
        val revision = response.revision ?: snapshot.remoteRevision
        libraryBooksDatabase.upsertLibraryBook(existing.copy(remoteRevision = revision))
    }
}

data class SyncLibraryBookSnapshot(
    val libraryBookId: String,
    val sourceContentHash: String?,
    val sourceContentHashAlgorithm: String?,
    val title: String,
    val author: String?,
    val format: String?,
    val remoteRevision: Long?,
    val metadataJson: String?,
    /** When Parrot Cloud deleted the book (its own clock); null while the book is alive there. */
    val deletedAt: String? = null,
)

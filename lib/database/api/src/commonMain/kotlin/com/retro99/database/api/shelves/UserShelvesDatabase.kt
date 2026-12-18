package com.retro99.database.api.shelves

import com.retro99.database.api.DataClearable
import kotlinx.coroutines.flow.Flow

/** One change in [UserShelvesDatabase.applyEdits]. */
sealed interface ShelfEdit {
    data class AddToShelf(val shelfId: String, val bookUuid: String) : ShelfEdit
    data class RemoveFromShelf(val shelfId: String, val bookUuid: String) : ShelfEdit
    data class AddTag(val bookUuid: String, val tag: String) : ShelfEdit
    data class RemoveTag(val bookUuid: String, val tag: String) : ShelfEdit
}

/** A shelf the reader made, in the reader's shelf order (creation order until reordered). */
data class UserShelfEntity(val id: String, val name: String)

/**
 * Shelves and free-text tags the reader puts books on; per profile (one database each). They sync
 * through Parrot Cloud: edits mark rows unsynced, deletes queue an outbox entry (see [ShelfSyncRow]).
 */
interface UserShelvesDatabase : DataClearable {
    fun observeShelves(): Flow<List<UserShelfEntity>>

    /** Shelf id to the books on it, in shelf order (the order they were added until reordered). */
    fun observeShelfBooks(): Flow<Map<String, List<String>>>

    /** Book uuid to its tags, sorted. */
    fun observeTags(): Flow<Map<String, List<String>>>

    /** Returns the new shelf's id. */
    suspend fun createShelf(name: String): String
    suspend fun renameShelf(id: String, name: String)
    suspend fun deleteShelf(id: String)

    /** Puts shelves in this order; shelves not listed keep their place after them. Syncs like a rename. */
    suspend fun reorderShelves(shelfIds: List<String>)
    suspend fun addBookToShelf(shelfId: String, bookUuid: String)
    suspend fun removeBookFromShelf(shelfId: String, bookUuid: String)

    /** Removes current memberships atomically and returns each removed row keyed by its requested book id. */
    suspend fun removeShelfBooks(shelfId: String, bookUuids: Collection<String>): Map<String, ShelfSyncRow.ShelfBook>

    /** Restores missing memberships at their recorded positions without moving any other books. */
    suspend fun restoreShelfBooks(shelfId: String, removed: Collection<ShelfSyncRow.ShelfBook>)

    /** Puts the shelf's books in this order; books on the shelf but not listed keep their place after them. */
    suspend fun reorderShelfBooks(shelfId: String, bookUuids: List<String>)
    suspend fun addTag(bookUuid: String, tag: String)
    suspend fun removeTag(bookUuid: String, tag: String)

    /** Many adds and removes in one transaction, each as its single call above would do it (bulk actions). */
    suspend fun applyEdits(edits: List<ShelfEdit>)

    /** Rows Parrot Cloud does not have as they are now (made or changed since the last sync). */
    suspend fun getUnsynced(): List<ShelfSyncRow>

    /** The stored row with [row]'s key, as it is now, or null when it is gone. */
    suspend fun getCurrent(row: ShelfSyncRow): ShelfSyncRow?

    /** Records Parrot Cloud's [revision] for [sent], unless the row changed after [sent] was read. */
    suspend fun markSynced(sent: ShelfSyncRow, revision: Long)

    /**
     * Stores a row from Parrot Cloud when it is as new as this device's or newer (the later
     * updated_at wins, as on the server). [deleted] removes the row; a deleted shelf takes its books.
     */
    suspend fun applyRemote(row: ShelfSyncRow, deleted: Boolean, revision: Long): Boolean
}

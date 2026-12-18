package com.retro99.books.domain

import kotlinx.coroutines.flow.Flow

/**
 * A shelf the reader made: a named, ordered list of books; a book can be on many.
 * Not [com.retro99.books.domain.model.CollectionDomainModel], which is a server's own collection.
 */
data class UserShelf(val id: String, val name: String, val bookUuids: List<String>)

/** What a bulk change did, with the successful requested ids for a shelf removal. */
class ShelfBatch(
    val changed: Int,
    val removedBookUuids: Set<String> = emptySet(),
    val undo: suspend () -> Unit,
)

/** The reader's shelves and free-text tags, local to this profile. Names and tags are trimmed; blank ones are ignored. */
interface ShelvesRepository {
    fun observeShelves(): Flow<List<UserShelf>>

    /** Book uuid to its tags, sorted. */
    fun observeBookTags(): Flow<Map<String, List<String>>>

    /** Returns the new shelf's id, or null for a blank name. */
    suspend fun createShelf(name: String): String?
    suspend fun renameShelf(id: String, name: String)
    suspend fun deleteShelf(id: String)
    suspend fun addBookToShelf(shelfId: String, bookUuid: String)
    suspend fun removeBookFromShelf(shelfId: String, bookUuid: String)

    /** Sets the order of the shelves (the shelves row and every shelf list). */
    suspend fun reorderShelves(shelfIds: List<String>)

    /** Sets the shelf's book order ("Shelf order" in the library). */
    suspend fun reorderShelfBooks(shelfId: String, bookUuids: List<String>)
    suspend fun addTag(bookUuid: String, tag: String)
    suspend fun removeTag(bookUuid: String, tag: String)

    /** Puts every book on every shelf it is not on yet; never takes a book off. One transaction. */
    suspend fun addBooksToShelves(bookUuids: Collection<String>, shelfIds: Collection<String>): ShelfBatch

    /** Adds [add] to the books missing them and takes [remove] off those that have them (tags ignore case). One transaction. */
    suspend fun setTags(bookUuids: Collection<String>, add: Collection<String>, remove: Collection<String>): ShelfBatch

    /** Takes the books off the shelf. One transaction. */
    suspend fun removeBooksFromShelf(shelfId: String, bookUuids: Collection<String>): ShelfBatch

    /** Smart shelves, in the order they were made. */
    fun observeSmartShelves(): Flow<List<SmartShelf>>

    /** Returns the new smart shelf's id, or null for a blank name or no rules. */
    suspend fun createSmartShelf(name: String, matchAll: Boolean, rules: List<SmartRule>): String?
    suspend fun updateSmartShelf(id: String, name: String, matchAll: Boolean, rules: List<SmartRule>)
    suspend fun deleteSmartShelf(id: String)
}

package com.retro99.books.data

import com.retro99.books.domain.ShelvesRepository
import com.retro99.books.domain.ShelfBatch
import com.retro99.books.domain.SmartRule
import com.retro99.books.domain.SmartShelf
import com.retro99.books.domain.UserShelf
import com.retro99.books.domain.decodeSmartRules
import com.retro99.books.domain.encodeSmartRules
import com.retro99.database.api.shelves.ShelfEdit
import com.retro99.database.api.shelves.SmartShelvesDatabase
import com.retro99.database.api.shelves.UserShelvesDatabase
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

@Single(binds = [ShelvesRepository::class])
internal class ShelvesDataRepository(
    @Provided private val database: UserShelvesDatabase,
    @Provided private val smartShelves: SmartShelvesDatabase,
) : ShelvesRepository {

    override fun observeSmartShelves(): Flow<List<SmartShelf>> = smartShelves.observeSmartShelves().map { rows ->
        rows.map { SmartShelf(it.id, it.name, it.matchAll, decodeSmartRules(it.rulesJson)) }
    }

    override suspend fun createSmartShelf(name: String, matchAll: Boolean, rules: List<SmartRule>): String? {
        val trimmed = name.trim()
        if (trimmed.isEmpty() || rules.isEmpty()) return null
        return smartShelves.createSmartShelf(trimmed, matchAll, encodeSmartRules(rules))
    }

    override suspend fun updateSmartShelf(id: String, name: String, matchAll: Boolean, rules: List<SmartRule>) {
        val trimmed = name.trim()
        if (trimmed.isEmpty() || rules.isEmpty()) return
        smartShelves.updateSmartShelf(id, trimmed, matchAll, encodeSmartRules(rules))
    }

    override suspend fun deleteSmartShelf(id: String) = smartShelves.deleteSmartShelf(id)

    override fun observeShelves(): Flow<List<UserShelf>> =
        combine(database.observeShelves(), database.observeShelfBooks()) { shelves, books ->
            shelves.map { shelf -> UserShelf(shelf.id, shelf.name, books[shelf.id].orEmpty()) }
        }

    override fun observeBookTags(): Flow<Map<String, List<String>>> = database.observeTags()

    override suspend fun createShelf(name: String): String? =
        name.trim().takeIf { it.isNotEmpty() }?.let { database.createShelf(it) }

    override suspend fun renameShelf(id: String, name: String) {
        name.trim().takeIf { it.isNotEmpty() }?.let { database.renameShelf(id, it) }
    }

    override suspend fun deleteShelf(id: String) = database.deleteShelf(id)

    override suspend fun addBookToShelf(shelfId: String, bookUuid: String) =
        database.addBookToShelf(shelfId, bookUuid)

    override suspend fun removeBookFromShelf(shelfId: String, bookUuid: String) =
        database.removeBookFromShelf(shelfId, bookUuid)

    override suspend fun reorderShelves(shelfIds: List<String>) = database.reorderShelves(shelfIds)

    override suspend fun reorderShelfBooks(shelfId: String, bookUuids: List<String>) =
        database.reorderShelfBooks(shelfId, bookUuids)

    override suspend fun addTag(bookUuid: String, tag: String) {
        tag.trim().takeIf { it.isNotEmpty() }?.let { database.addTag(bookUuid, it) }
    }

    override suspend fun removeTag(bookUuid: String, tag: String) = database.removeTag(bookUuid, tag)

    override suspend fun addBooksToShelves(bookUuids: Collection<String>, shelfIds: Collection<String>): ShelfBatch {
        val onShelves = database.observeShelfBooks().first()
        return apply(
            shelfIds.flatMap { shelfId ->
                bookUuids.filter { it !in onShelves[shelfId].orEmpty() }.map { ShelfEdit.AddToShelf(shelfId, it) }
            },
        )
    }

    override suspend fun setTags(bookUuids: Collection<String>, add: Collection<String>, remove: Collection<String>): ShelfBatch {
        val tags = database.observeTags().first()
        fun stored(book: String, tag: String) = tags[book].orEmpty().firstOrNull { it.equals(tag, ignoreCase = true) }
        val adds = add.map { it.trim() }.filter { it.isNotEmpty() }.flatMap { tag ->
            bookUuids.filter { stored(it, tag) == null }.map { ShelfEdit.AddTag(it, tag) }
        }
        val removes = remove.flatMap { tag ->
            bookUuids.mapNotNull { book -> stored(book, tag)?.let { ShelfEdit.RemoveTag(book, it) } }
        }
        return apply(adds + removes)
    }

    override suspend fun removeBooksFromShelf(shelfId: String, bookUuids: Collection<String>): ShelfBatch {
        val removed = database.removeShelfBooks(shelfId, bookUuids)
        return ShelfBatch(removed.size, removed.keys) { database.restoreShelfBooks(shelfId, removed.values) }
    }

    /** Applies [edits] and returns their exact opposite as the undo. */
    private suspend fun apply(edits: List<ShelfEdit>): ShelfBatch {
        database.applyEdits(edits)
        val inverse = edits.map { edit ->
            when (edit) {
                is ShelfEdit.AddToShelf -> ShelfEdit.RemoveFromShelf(edit.shelfId, edit.bookUuid)
                is ShelfEdit.RemoveFromShelf -> ShelfEdit.AddToShelf(edit.shelfId, edit.bookUuid)
                is ShelfEdit.AddTag -> ShelfEdit.RemoveTag(edit.bookUuid, edit.tag)
                is ShelfEdit.RemoveTag -> ShelfEdit.AddTag(edit.bookUuid, edit.tag)
            }
        }
        return ShelfBatch(edits.size) { database.applyEdits(inverse) }
    }
}

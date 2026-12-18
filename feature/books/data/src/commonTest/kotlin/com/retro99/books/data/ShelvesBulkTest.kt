package com.retro99.books.data

import com.retro99.database.api.shelves.ShelfEdit
import com.retro99.database.api.shelves.ShelfSyncRow
import com.retro99.database.api.shelves.UserShelfEntity
import com.retro99.database.api.shelves.UserShelvesDatabase
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class ShelvesBulkTest {

    /** Shelf books and tags in memory; [applyEdits] as the DAO does it (adds ignore what is there). */
    private class Fake : UserShelvesDatabase {
        val shelfBooks = MutableStateFlow(mapOf("s" to listOf("a", "b")))
        val tags = MutableStateFlow(mapOf("a" to listOf("Cosy")))
        val batches = mutableListOf<List<ShelfEdit>>()
        override fun observeShelves(): Flow<List<UserShelfEntity>> = MutableStateFlow(listOf(UserShelfEntity("s", "S")))
        override fun observeShelfBooks() = shelfBooks
        override fun observeTags() = tags
        override suspend fun applyEdits(edits: List<ShelfEdit>) {
            batches += edits
            edits.forEach { edit ->
                when (edit) {
                    is ShelfEdit.AddToShelf -> shelfBooks.value = shelfBooks.value + (edit.shelfId to (shelfBooks.value[edit.shelfId].orEmpty() - edit.bookUuid + edit.bookUuid))
                    is ShelfEdit.RemoveFromShelf -> shelfBooks.value = shelfBooks.value + (edit.shelfId to (shelfBooks.value[edit.shelfId].orEmpty() - edit.bookUuid))
                    is ShelfEdit.AddTag -> tags.value = tags.value + (edit.bookUuid to (tags.value[edit.bookUuid].orEmpty() + edit.tag))
                    is ShelfEdit.RemoveTag -> tags.value = tags.value + (edit.bookUuid to (tags.value[edit.bookUuid].orEmpty() - edit.tag))
                }
            }
        }
        override suspend fun removeShelfBooks(shelfId: String, bookUuids: Collection<String>): Map<String, ShelfSyncRow.ShelfBook> {
            val removed = shelfBooks.value[shelfId].orEmpty().mapIndexedNotNull { index, uuid ->
                if (uuid in bookUuids) uuid to ShelfSyncRow.ShelfBook(shelfId, uuid, index.toLong(), 0, 0) else null
            }.toMap()
            applyEdits(removed.keys.map { ShelfEdit.RemoveFromShelf(shelfId, it) })
            return removed
        }
        override suspend fun restoreShelfBooks(shelfId: String, removed: Collection<ShelfSyncRow.ShelfBook>) {
            val books = shelfBooks.value[shelfId].orEmpty().toMutableList()
            removed.forEach { book -> books.add(book.position.toInt().coerceAtMost(books.size), book.bookUuid) }
            shelfBooks.value = shelfBooks.value + (shelfId to books)
        }

        override suspend fun reorderShelfBooks(shelfId: String, bookUuids: List<String>) {
            val current = shelfBooks.value[shelfId].orEmpty()
            shelfBooks.value = shelfBooks.value + (shelfId to (bookUuids.filter { it in current } + current.filter { it !in bookUuids }))
        }
        override suspend fun createShelf(name: String) = "x"
        override suspend fun renameShelf(id: String, name: String) = Unit
        override suspend fun deleteShelf(id: String) = Unit
        override suspend fun reorderShelves(shelfIds: List<String>) = Unit
        override suspend fun addBookToShelf(shelfId: String, bookUuid: String) = Unit
        override suspend fun removeBookFromShelf(shelfId: String, bookUuid: String) = Unit
        override suspend fun addTag(bookUuid: String, tag: String) = Unit
        override suspend fun removeTag(bookUuid: String, tag: String) = Unit
        override suspend fun getUnsynced(): List<ShelfSyncRow> = emptyList()
        override suspend fun getCurrent(row: ShelfSyncRow): ShelfSyncRow? = null
        override suspend fun markSynced(sent: ShelfSyncRow, revision: Long) = Unit
        override suspend fun applyRemote(row: ShelfSyncRow, deleted: Boolean, revision: Long) = false
        override suspend fun clearAllData() = Unit
    }

    @Test
    fun addingOnlyAddsWhatIsMissingAndUndoTakesExactlyThatBack() = runTest {
        val db = Fake()
        val batch = ShelvesDataRepository(db, NoSmartShelves).addBooksToShelves(listOf("a", "c"), listOf("s"))
        assertEquals(1, batch.changed)
        assertEquals(listOf("a", "b", "c"), db.shelfBooks.value["s"])
        batch.undo()
        assertEquals(listOf("a", "b"), db.shelfBooks.value["s"])
    }

    @Test
    fun tagsChangeOnlyWhereNeededAndUndoRestoresThem() = runTest {
        val db = Fake()
        val batch = ShelvesDataRepository(db, NoSmartShelves).setTags(listOf("a", "b"), add = setOf("Winter"), remove = setOf("cosy"))
        assertEquals(listOf(ShelfEdit.AddTag("a", "Winter"), ShelfEdit.AddTag("b", "Winter"), ShelfEdit.RemoveTag("a", "Cosy")), db.batches.single())
        batch.undo()
        assertEquals(mapOf("a" to listOf("Cosy"), "b" to emptyList()), db.tags.value)
    }

    @Test
    fun removingFromAShelfUndoesBackIntoItsPlace() = runTest {
        val db = Fake()
        val batch = ShelvesDataRepository(db, NoSmartShelves).removeBooksFromShelf("s", listOf("a", "z"))
        assertEquals(1, batch.changed)
        assertEquals(setOf("a"), batch.removedBookUuids)
        assertEquals(listOf("b"), db.shelfBooks.value["s"])
        batch.undo()
        assertEquals(listOf("a", "b"), db.shelfBooks.value["s"])
    }

    @Test
    fun undoShelfRemovalKeepsLaterReordering() = runTest {
        val db = Fake()
        db.shelfBooks.value = mapOf("s" to listOf("a", "b", "c"))
        val batch = ShelvesDataRepository(db, NoSmartShelves).removeBooksFromShelf("s", listOf("c", "outside"))
        db.reorderShelfBooks("s", listOf("b", "a"))
        batch.undo()
        assertEquals(listOf("b", "a", "c"), db.shelfBooks.value["s"])
    }
}

private object NoSmartShelves : com.retro99.database.api.shelves.SmartShelvesDatabase {
    override fun observeSmartShelves() =
        kotlinx.coroutines.flow.flowOf(emptyList<com.retro99.database.api.shelves.SmartShelfEntity>())
    override suspend fun createSmartShelf(name: String, matchAll: Boolean, rulesJson: String) = "id"
    override suspend fun updateSmartShelf(id: String, name: String, matchAll: Boolean, rulesJson: String) = Unit
    override suspend fun deleteSmartShelf(id: String) = Unit
}

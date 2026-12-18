package com.retro99.database.implementation

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.retro99.database.api.library.LibraryBookEntity
import com.retro99.database.api.shelves.ShelfSyncRow
import com.retro99.database.api.sync.SyncOutboxEntry
import com.retro99.database.implementation.dao.library.deleteBookFromDeviceRows
import com.retro99.database.implementation.dao.library.mergeLibraryBookRows
import com.retro99.database.implementation.dao.library.renameLibraryBookRows
import com.retro99.database.implementation.dao.sync.enqueue
import com.retro99.database.implementation.dao.library.upsertLibraryBookRow
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * QA-BUG-0487: highlights, notes and bookmarks of a book that is really deleted are tombstoned (and the
 * deletion is queued for Parrot Cloud); a book that only leaves this device while Parrot Cloud holds it keeps them.
 */
class SavedItemsOfRemovedBookTest {

    private lateinit var driver: JdbcSqliteDriver
    private lateinit var database: AppDatabase

    @BeforeTest
    fun setup() {
        driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        AppDatabase.Schema.create(driver)
        database = AppDatabase(driver)
    }

    @AfterTest
    fun tearDown() {
        driver.close()
    }

    // Owner rule (round 2): a delete reaches Parrot Cloud only when the book itself is deleted account-wide.
    // A book removed from this device with no cloud revision (signed out, another account, a rename not yet pushed)
    // tombstones only the items that were never pushed, and leaves the synced ones, which other phones made, alone.
    @Test
    fun `signed out removal tombstones only the items that were never pushed and queues nothing`() {
        database.upsertLibraryBookRow(book(BOOK, remoteRevision = null))
        item("synced", BOOK, remoteRevision = 4)
        item("local", BOOK)
        item("other", OTHER)

        database.deleteBookFromDeviceRows(BOOK)

        assertNull(database.savedItemQueries.getSavedItemById("synced").executeAsOne().deleted_at)
        assertNotNull(database.savedItemQueries.getSavedItemById("local").executeAsOne().deleted_at)
        assertNull(database.savedItemQueries.getSavedItemById("other").executeAsOne().deleted_at)
        assertEquals(emptyList(), savedItemMutations())
    }

    @Test
    fun `a really deleted book takes the tags of its saved items with it`() {
        database.upsertLibraryBookRow(book(BOOK, remoteRevision = 3))
        item("tagged", BOOK, remoteRevision = 4)
        database.userShelfQueries.addSavedItemTag("tagged", "fav", 1L)

        database.upsertLibraryBookRow(book(BOOK, remoteRevision = 3).copy(deletedAt = "2026-10-01T00:00:00Z"))

        assertEquals(emptyList(), database.userShelfQueries.getSavedItemTagsForItem("tagged").executeAsList())
    }

    @Test
    fun `a book Parrot Cloud deleted queues the delete of each tag of its saved items`() {
        database.upsertLibraryBookRow(book(BOOK, remoteRevision = 3))
        item("tagged", BOOK, remoteRevision = 4)
        database.userShelfQueries.addSavedItemTag("tagged", "fav", 1L)

        database.upsertLibraryBookRow(book(BOOK, remoteRevision = 3).copy(deletedAt = "2026-10-01T00:00:00Z"))

        val tagMutations = tagMutations("tagged", "fav")
        assertEquals(listOf(SyncOutboxEntry.OPERATION_DELETE), tagMutations)
    }

    @Test
    fun `a book leaving the device drops the pending tag push of an item never pushed and queues no delete`() {
        database.upsertLibraryBookRow(book(BOOK, remoteRevision = null))
        item("local", BOOK)
        database.userShelfQueries.addSavedItemTag("local", "fav", 1L)
        val row = ShelfSyncRow.SavedItemTag("local", "fav", 1L, 1L)
        database.syncOutboxQueries.enqueue(SyncOutboxEntry.new(row.entityType, row.entityId, SyncOutboxEntry.OPERATION_UPSERT, "{}"))

        database.deleteBookFromDeviceRows(BOOK)

        assertEquals(emptyList(), database.userShelfQueries.getSavedItemTagsForItem("local").executeAsList())
        assertEquals(emptyList(), tagMutations("local", "fav"))
    }

    @Test
    fun `removal while signed in to another account keeps the synced items and queues nothing`() {
        database.upsertLibraryBookRow(book(BOOK, remoteRevision = null))
        item("fromAnotherPhone", BOOK, remoteRevision = 9)

        database.deleteBookFromDeviceRows(BOOK)

        assertNull(database.savedItemQueries.getSavedItemById("fromAnotherPhone").executeAsOne().deleted_at)
        assertEquals(emptyList(), savedItemMutations())
    }

    @Test
    fun `a rename then a removal before the first push keeps the synced items`() {
        database.upsertLibraryBookRow(book(BOOK, remoteRevision = 7))
        item("synced", BOOK, remoteRevision = 4)
        database.renameLibraryBookRows(BOOK, OTHER, SyncOutboxEntry.new("library_book", OTHER, "upsert", "{}"))
        assertNull(database.libraryBookQueries.getLibraryBookById(OTHER).executeAsOne().remote_revision)

        database.deleteBookFromDeviceRows(OTHER)

        assertNull(database.savedItemQueries.getSavedItemById("synced").executeAsOne().deleted_at)
        assertEquals(emptyList(), savedItemMutations())
    }

    @Test
    fun `an item never pushed loses its pending upsert instead of queueing a delete`() {
        database.upsertLibraryBookRow(book(BOOK, remoteRevision = null))
        item("local", BOOK)
        database.syncOutboxQueries.enqueue(SyncOutboxEntry.new(SyncOutboxEntry.ENTITY_TYPE_SAVED_ITEM, "local", SyncOutboxEntry.OPERATION_UPSERT, "{}"))

        database.deleteBookFromDeviceRows(BOOK)

        assertNotNull(database.savedItemQueries.getSavedItemById("local").executeAsOne().deleted_at)
        assertEquals(emptyList(), savedItemMutations())
    }

    @Test
    fun `an item keyed only by the book key is tombstoned with the book`() {
        database.upsertLibraryBookRow(book(BOOK, remoteRevision = 7))
        item("byKey", "not-the-book", bookKey = "library:$BOOK", remoteRevision = 4)

        database.upsertLibraryBookRow(book(BOOK, remoteRevision = 8).copy(deletedAt = "2026-11-17T00:00:00Z"))

        assertNotNull(database.savedItemQueries.getSavedItemById("byKey").executeAsOne().deleted_at)
        assertEquals(listOf("byKey"), savedItemMutations().map { it.entity_id })
    }

    @Test
    fun `an unpushed item keyed only by the book key is tombstoned when the book leaves the device`() {
        database.upsertLibraryBookRow(book(BOOK, remoteRevision = null))
        item("byKey", "not-the-book", bookKey = "library:$BOOK")

        database.deleteBookFromDeviceRows(BOOK)

        assertNotNull(database.savedItemQueries.getSavedItemById("byKey").executeAsOne().deleted_at)
    }

    @Test
    fun `items merged into a survivor Parrot Cloud already deleted are not tombstoned`() {
        database.upsertLibraryBookRow(book(OTHER, remoteRevision = 3).copy(deletedAt = "2026-11-01T00:00:00Z"))
        database.upsertLibraryBookRow(book(BOOK, remoteRevision = null))
        item("moved", BOOK, remoteRevision = 4)

        database.mergeLibraryBookRows(fromId = BOOK, intoId = OTHER)

        val moved = database.savedItemQueries.getSavedItemById("moved").executeAsOne()
        assertEquals(OTHER, moved.book_uuid)
        assertNull(moved.deleted_at)
        assertEquals(emptyList(), savedItemMutations())
    }

    @Test
    fun `removing a book from the device while Parrot Cloud holds it keeps its saved items`() {
        database.upsertLibraryBookRow(book(BOOK, remoteRevision = 7))
        item("a", BOOK, remoteRevision = 4)

        database.deleteBookFromDeviceRows(BOOK)

        assertNull(database.savedItemQueries.getSavedItemById("a").executeAsOne().deleted_at)
        assertEquals(emptyList(), savedItemMutations())
    }

    @Test
    fun `a book Parrot Cloud deleted tombstones its saved items`() {
        database.upsertLibraryBookRow(book(BOOK, remoteRevision = 7))
        item("a", BOOK, remoteRevision = 4)

        database.upsertLibraryBookRow(book(BOOK, remoteRevision = 8).copy(deletedAt = "2026-11-17T00:00:00Z"))

        assertNotNull(database.savedItemQueries.getSavedItemById("a").executeAsOne().deleted_at)
        assertEquals(listOf("a"), savedItemMutations().map { it.entity_id })
    }

    @Test
    fun `an item that is already deleted is not queued again`() {
        database.upsertLibraryBookRow(book(BOOK, remoteRevision = null))
        item("gone", BOOK, deletedAt = "2026-11-01T00:00:00Z")

        database.deleteBookFromDeviceRows(BOOK)

        assertEquals("2026-11-01T00:00:00Z", database.savedItemQueries.getSavedItemById("gone").executeAsOne().deleted_at)
        assertEquals(emptyList(), savedItemMutations())
    }

    // Round 3 item 1: a never-pushed item tombstoned by a device-only removal may have reached the cloud with its ack lost.
    // The "never acknowledged" sweep must not turn the tombstone into a cloud delete.
    @Test
    fun `an item tombstoned by a device only removal is not swept up as unsynced`() {
        database.upsertLibraryBookRow(book(BOOK, remoteRevision = null))
        item("local", BOOK)

        database.deleteBookFromDeviceRows(BOOK)

        assertNotNull(database.savedItemQueries.getSavedItemById("local").executeAsOne().deleted_at)
        assertEquals(emptyList(), database.savedItemQueries.getUnsyncedSavedItems().executeAsList().map { it.id })
    }

    @Test
    fun `a live never pushed item is still swept up as unsynced`() {
        database.upsertLibraryBookRow(book(BOOK, remoteRevision = null))
        item("local", BOOK)

        assertEquals(listOf("local"), database.savedItemQueries.getUnsyncedSavedItems().executeAsList().map { it.id })
    }

    // Round 3 item 2: the tombstone happens on the transition to deleted, not on every save of an already deleted row.
    @Test
    fun `a later save of a cloud deleted survivor keeps the items merged into it`() {
        database.upsertLibraryBookRow(book(OTHER, remoteRevision = 3).copy(deletedAt = "2026-11-01T00:00:00Z"))
        database.upsertLibraryBookRow(book(BOOK, remoteRevision = null))
        item("moved", BOOK, remoteRevision = 4)
        database.mergeLibraryBookRows(fromId = BOOK, intoId = OTHER)

        database.upsertLibraryBookRow(book(OTHER, remoteRevision = 4).copy(deletedAt = "2026-11-01T00:00:00Z"))

        assertNull(database.savedItemQueries.getSavedItemById("moved").executeAsOne().deleted_at)
        assertEquals(emptyList(), savedItemMutations())
    }

    // Round 3 item 4 (QA-BUG-0875): an item is the book's by uuid or by key; both move, both fields are rewritten.
    @Test
    fun `a merge moves an item that only the book key names`() {
        database.upsertLibraryBookRow(book(OTHER, remoteRevision = 3))
        database.upsertLibraryBookRow(book(BOOK, remoteRevision = null))
        item("byKey", "not-the-book", bookKey = "library:$BOOK", remoteRevision = 4)

        database.mergeLibraryBookRows(fromId = BOOK, intoId = OTHER)

        val moved = database.savedItemQueries.getSavedItemById("byKey").executeAsOne()
        assertEquals("library:$OTHER", moved.book_key)
        assertEquals(OTHER, moved.book_uuid)
    }

    @Test
    fun `a rename to a new id moves an item that only the book key names`() {
        database.upsertLibraryBookRow(book(BOOK, remoteRevision = 7))
        item("byKey", "not-the-book", bookKey = "library:$BOOK", remoteRevision = 4)

        database.renameLibraryBookRows(BOOK, OTHER, SyncOutboxEntry.new("library_book", OTHER, "upsert", "{}"))

        val moved = database.savedItemQueries.getSavedItemById("byKey").executeAsOne()
        assertEquals("library:$OTHER", moved.book_key)
        assertEquals(OTHER, moved.book_uuid)
    }

    @Test
    fun `a crash while tombstoning leaves the book live so the deletion fires again`() {
        database.upsertLibraryBookRow(book(BOOK, remoteRevision = 7))
        item("mine", BOOK, remoteRevision = 4)
        driver.execute(null, "CREATE TRIGGER crash BEFORE UPDATE OF deleted_at ON saved_items BEGIN SELECT RAISE(ABORT, 'crash'); END", 0)

        assertFailsWith<Exception> { database.upsertLibraryBookRow(book(BOOK, remoteRevision = 8).copy(deletedAt = "2026-11-17T00:00:00Z")) }

        assertNull(database.libraryBookQueries.getLibraryBookById(BOOK).executeAsOne().deleted_at)
    }

    private fun tagMutations(itemId: String, tag: String): List<String> {
        val row = ShelfSyncRow.SavedItemTag(itemId, tag, 1L, 1L)
        return database.syncOutboxQueries.getAllMutations().executeAsList().filter { it.entity_type == row.entityType && it.entity_id == row.entityId }.map { it.operation }
    }

    private fun savedItemMutations() = database.syncOutboxQueries.getAllMutations().executeAsList()
        .filter { it.entity_type == SyncOutboxEntry.ENTITY_TYPE_SAVED_ITEM }

    private fun book(id: String, remoteRevision: Long?) = LibraryBookEntity(
        libraryBookId = id,
        title = "Book $id",
        addedAt = "2026-09-30T00:00:00Z",
        remoteRevision = remoteRevision,
    )

    private fun item(id: String, bookUuid: String, remoteRevision: Long? = null, deletedAt: String? = null, bookKey: String = "library:$bookUuid") {
        database.savedItemQueries.upsertSavedItem(
            id = id, book_key = bookKey, book_uuid = bookUuid, book_title = null, book_author = null,
            type = "bookmark", href = "c1", media_type = null, progression = null, total_progression = null,
            position = null, chapter_title = null, text_before = null, text_quote = null, text_after = null,
            color = null, note = null, audio_href = null, audio_ms = null, snippet_pending = 0,
            created_at = "2026-09-01", updated_at = "2026-09-01", deleted_at = deletedAt,
            remote_revision = remoteRevision, word_selected = null, word_headword = null,
            word_language = null, word_gloss = null, word_part_of_speech = null,
        )
    }

    private companion object {
        const val BOOK = "11111111-1111-4111-8111-111111111111"
        const val OTHER = "22222222-2222-4222-8222-222222222222"
    }
}

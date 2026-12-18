package com.retro99.database.implementation.dao.shelves

import com.retro99.database.implementation.dao.library.bookWriteTarget
import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import com.retro99.base.nowMillis
import com.retro99.database.api.shelves.SavedItemTagsDatabase
import com.retro99.database.api.shelves.ShelfEdit
import com.retro99.database.api.shelves.ShelfSyncRow
import com.retro99.database.api.shelves.SmartShelfEntity
import com.retro99.database.api.shelves.SmartShelvesDatabase
import com.retro99.database.api.shelves.UserShelfEntity
import com.retro99.database.api.shelves.UserShelvesDatabase
import com.retro99.database.api.sync.SyncOutboxEntry
import com.retro99.database.api.sync.remoteWins
import com.retro99.database.implementation.AppDatabase
import com.retro99.database.implementation.DatabaseManager
import com.retro99.database.implementation.Saved_item_tag
import com.retro99.database.implementation.User_book_tag
import com.retro99.database.implementation.User_shelf
import com.retro99.database.implementation.User_shelf_book
import com.retro99.database.implementation.User_smart_shelf
import com.retro99.database.implementation.dao.sync.enqueue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.uuid.Uuid

internal class UserShelvesSqlDelightDao(
    private val databaseManager: DatabaseManager,
) : UserShelvesDatabase, SmartShelvesDatabase, SavedItemTagsDatabase {

    override fun observeShelves(): Flow<List<UserShelfEntity>> =
        databaseManager.observe { userShelfQueries.getAllShelves().asFlow().mapToList(Dispatchers.IO) }
            .map { rows -> rows.map { row -> UserShelfEntity(row.id, row.name) } }

    override fun observeShelfBooks(): Flow<Map<String, List<String>>> =
        databaseManager.observe { userShelfQueries.getAllShelfBooks().asFlow().mapToList(Dispatchers.IO) }
            .map { rows -> rows.groupBy({ it.shelf_id }, { it.book_uuid }) }

    override fun observeTags(): Flow<Map<String, List<String>>> =
        databaseManager.observe { userShelfQueries.getAllBookTags().asFlow().mapToList(Dispatchers.IO) }
            .map { rows -> rows.groupBy({ it.book_uuid }, { it.tag }) }

    override suspend fun createShelf(name: String): String {
        val id = Uuid.random().toString()
        val now = nowMillis()
        databaseManager.write { userShelfQueries.insertShelf(id, name, now, now) }
        return id
    }

    override suspend fun renameShelf(id: String, name: String) {
        databaseManager.write { userShelfQueries.renameShelf(name, nowMillis(), id) }
    }

    override suspend fun deleteShelf(id: String) {
        databaseManager.write {
            transaction {
                val shelf = userShelfQueries.getShelf(id).executeAsOneOrNull() ?: return@transaction
                userShelfQueries.deleteShelfBooks(id)
                userShelfQueries.deleteShelf(id)
                // Other devices drop the shelf's books with it.
                enqueueDelete(shelf.toRow())
            }
        }
    }

    override suspend fun addBookToShelf(shelfId: String, bookUuid: String) {
        databaseManager.write { bookWriteTarget(bookUuid)?.let { id -> userShelfQueries.addBookToShelf(shelfId, id, nowMillis()) } }
    }

    override suspend fun removeBookFromShelf(shelfId: String, bookUuid: String) {
        databaseManager.write { transaction { bookWriteTarget(bookUuid)?.let { id -> removeShelfBookRow(shelfId, id) } } }
    }

    override suspend fun removeShelfBooks(shelfId: String, bookUuids: Collection<String>): Map<String, ShelfSyncRow.ShelfBook> =
        databaseManager.write {
            transactionWithResult {
                buildMap {
                    for (requested in bookUuids) {
                        val book = bookWriteTarget(requested) ?: continue
                        val removed = removeShelfBookRow(shelfId, book) ?: continue
                        put(requested, removed)
                    }
                }
            }
        }

    override suspend fun restoreShelfBooks(shelfId: String, removed: Collection<ShelfSyncRow.ShelfBook>) {
        if (removed.isEmpty()) return
        databaseManager.write {
            transaction {
                if (userShelfQueries.getShelf(shelfId).executeAsOneOrNull() == null) return@transaction
                val now = nowMillis()
                for (row in removed) {
                    val book = bookWriteTarget(row.bookUuid) ?: continue
                    if (userShelfQueries.getShelfBook(shelfId, book).executeAsOneOrNull() == null) {
                        userShelfQueries.putShelfBook(shelfId, book, row.position, row.addedAt, now, null)
                    }
                }
            }
        }
    }

    private fun AppDatabase.removeShelfBookRow(shelfId: String, bookUuid: String): ShelfSyncRow.ShelfBook? {
        val row = userShelfQueries.getShelfBook(shelfId, bookUuid).executeAsOneOrNull()?.toRow() ?: return null
        userShelfQueries.removeBookFromShelf(shelfId, bookUuid)
        enqueueDelete(row)
        return row
    }

    private fun AppDatabase.removeTagRow(bookUuid: String, tag: String) {
        val row = userShelfQueries.getTag(bookUuid, tag).executeAsOneOrNull() ?: return
        userShelfQueries.removeTag(bookUuid, tag)
        enqueueDelete(row.toRow())
    }

    override suspend fun applyEdits(edits: List<ShelfEdit>) {
        if (edits.isEmpty()) return
        databaseManager.write {
            transaction {
                val now = nowMillis()
                edits.forEach { edit ->
                    when (edit) {
                        is ShelfEdit.AddToShelf -> bookWriteTarget(edit.bookUuid)?.let { userShelfQueries.addBookToShelf(edit.shelfId, it, now) }
                        is ShelfEdit.RemoveFromShelf -> bookWriteTarget(edit.bookUuid)?.let { removeShelfBookRow(edit.shelfId, it) }
                        is ShelfEdit.AddTag -> bookWriteTarget(edit.bookUuid)?.let { userShelfQueries.addTag(it, edit.tag, now) }
                        is ShelfEdit.RemoveTag -> bookWriteTarget(edit.bookUuid)?.let { removeTagRow(it, edit.tag) }
                    }
                }
            }
        }
    }

    override suspend fun reorderShelves(shelfIds: List<String>) {
        databaseManager.write {
            transaction {
                val rest = userShelfQueries.getAllShelves().executeAsList().map { it.id }.filter { it !in shelfIds }
                val now = nowMillis()
                (shelfIds.distinct() + rest).forEachIndexed { index, id -> userShelfQueries.setShelfPosition(index.toLong(), now, id) }
            }
        }
    }

    override suspend fun reorderShelfBooks(shelfId: String, bookUuids: List<String>) {
        databaseManager.write {
            transaction {
                // A book renamed under the list takes its place under its new id (QA-BUG-1109).
                val listed = bookUuids.mapNotNull { id -> bookWriteTarget(id) }
                // Unlisted books keep their relative order behind the listed ones.
                val rest = userShelfQueries.getAllShelfBooks().executeAsList()
                    .filter { it.shelf_id == shelfId && it.book_uuid !in listed }
                    .map { it.book_uuid }
                val now = nowMillis()
                (listed.distinct() + rest).forEachIndexed { index, uuid ->
                    userShelfQueries.setShelfBookPosition(index.toLong(), now, shelfId, uuid)
                }
            }
        }
    }

    override suspend fun addTag(bookUuid: String, tag: String) {
        databaseManager.write { bookWriteTarget(bookUuid)?.let { id -> userShelfQueries.addTag(id, tag, nowMillis()) } }
    }

    override suspend fun removeTag(bookUuid: String, tag: String) {
        databaseManager.write { transaction { bookWriteTarget(bookUuid)?.let { id -> removeTagRow(id, tag) } } }
    }

    override fun observeSmartShelves(): Flow<List<SmartShelfEntity>> =
        databaseManager.observe { userShelfQueries.getAllSmartShelves().asFlow().mapToList(Dispatchers.IO) }
            .map { rows -> rows.map { SmartShelfEntity(it.id, it.name, it.match_all != 0L, it.rules_json) } }

    override suspend fun createSmartShelf(name: String, matchAll: Boolean, rulesJson: String): String {
        val id = Uuid.random().toString()
        val now = nowMillis()
        databaseManager.write { userShelfQueries.insertSmartShelf(id, name, matchAll.toLong(), rulesJson, now, now) }
        return id
    }

    override suspend fun updateSmartShelf(id: String, name: String, matchAll: Boolean, rulesJson: String) {
        databaseManager.write { userShelfQueries.updateSmartShelf(name, matchAll.toLong(), rulesJson, nowMillis(), id) }
    }

    override suspend fun deleteSmartShelf(id: String) {
        databaseManager.write {
            transaction {
                val shelf = userShelfQueries.getSmartShelf(id).executeAsOneOrNull() ?: return@transaction
                userShelfQueries.deleteSmartShelf(id)
                enqueueDelete(shelf.toRow())
            }
        }
    }

    override fun observeSavedItemTags(): Flow<Map<String, List<String>>> =
        databaseManager.observe { userShelfQueries.getAllSavedItemTags().asFlow().mapToList(Dispatchers.IO) }
            .map { rows -> rows.groupBy({ it.saved_item_id }, { it.tag }) }

    override suspend fun addSavedItemTag(savedItemId: String, tag: String) {
        databaseManager.write { userShelfQueries.addSavedItemTag(savedItemId, tag, nowMillis()) }
    }

    override suspend fun removeSavedItemTag(savedItemId: String, tag: String) {
        databaseManager.write {
            transaction {
                val row = userShelfQueries.getSavedItemTag(savedItemId, tag).executeAsOneOrNull() ?: return@transaction
                userShelfQueries.removeSavedItemTag(savedItemId, row.tag)
                enqueueDelete(row.toRow())
            }
        }
    }

    override suspend fun removeAllSavedItemTags(savedItemId: String) {
        databaseManager.write {
            transaction {
                userShelfQueries.getSavedItemTagsForItem(savedItemId).executeAsList().forEach { row ->
                    userShelfQueries.removeSavedItemTag(savedItemId, row.tag)
                    enqueueDelete(row.toRow())
                }
            }
        }
    }

    override suspend fun getUnsynced(): List<ShelfSyncRow> = databaseManager.read {
        userShelfQueries.getUnsyncedShelves().executeAsList().map { it.toRow() } +
            userShelfQueries.getUnsyncedShelfBooks().executeAsList().map { it.toRow() } +
            userShelfQueries.getUnsyncedTags().executeAsList().map { it.toRow() } +
            userShelfQueries.getUnsyncedSmartShelves().executeAsList().map { it.toRow() } +
            userShelfQueries.getUnsyncedSavedItemTags().executeAsList().map { it.toRow() }
    }

    override suspend fun getCurrent(row: ShelfSyncRow): ShelfSyncRow? = databaseManager.read { current(row) }

    override suspend fun markSynced(sent: ShelfSyncRow, revision: Long) {
        databaseManager.write {
            when (sent) {
                is ShelfSyncRow.Shelf -> userShelfQueries.markShelfSynced(revision, sent.id, sent.updatedAt)
                is ShelfSyncRow.ShelfBook ->
                    userShelfQueries.markShelfBookSynced(revision, sent.shelfId, sent.bookUuid, sent.updatedAt)
                is ShelfSyncRow.Tag -> userShelfQueries.markTagSynced(revision, sent.bookUuid, sent.tag, sent.updatedAt)
                is ShelfSyncRow.SmartShelf -> userShelfQueries.markSmartShelfSynced(revision, sent.id, sent.updatedAt)
                is ShelfSyncRow.SavedItemTag ->
                    userShelfQueries.markSavedItemTagSynced(revision, sent.savedItemId, sent.tag, sent.updatedAt)
            }
        }
    }

    override suspend fun applyRemote(row: ShelfSyncRow, deleted: Boolean, revision: Long): Boolean =
        databaseManager.write {
            transactionWithResult {
                val local = current(row)
                if (!remoteWins(local?.updatedAt, row.updatedAt, tieToRemote = true)) return@transactionWithResult false
                if (deleted && local == null) return@transactionWithResult false
                when (row) {
                    is ShelfSyncRow.Shelf -> if (deleted) {
                        userShelfQueries.deleteShelfBooks(row.id)
                        userShelfQueries.deleteShelf(row.id)
                    } else {
                        userShelfQueries.putShelf(row.id, row.name, row.position, row.createdAt, row.updatedAt, revision)
                    }
                    is ShelfSyncRow.ShelfBook -> if (deleted) {
                        userShelfQueries.removeBookFromShelf(row.shelfId, row.bookUuid)
                    } else {
                        userShelfQueries.putShelfBook(row.shelfId, row.bookUuid, row.position, row.addedAt, row.updatedAt, revision)
                    }
                    is ShelfSyncRow.Tag -> if (deleted) {
                        userShelfQueries.removeTag(row.bookUuid, row.tag)
                    } else {
                        userShelfQueries.putTag(row.bookUuid, row.tag, row.addedAt, row.updatedAt, revision)
                    }
                    is ShelfSyncRow.SmartShelf -> if (deleted) {
                        userShelfQueries.deleteSmartShelf(row.id)
                    } else {
                        userShelfQueries.putSmartShelf(
                            row.id, row.name, row.position, row.matchAll.toLong(), row.rulesJson,
                            row.createdAt, row.updatedAt, revision,
                        )
                    }
                    is ShelfSyncRow.SavedItemTag -> if (deleted) {
                        userShelfQueries.removeSavedItemTag(row.savedItemId, row.tag)
                    } else {
                        userShelfQueries.putSavedItemTag(row.savedItemId, row.tag, row.addedAt, row.updatedAt, revision)
                    }
                }
                true
            }
        }

    private fun AppDatabase.current(row: ShelfSyncRow): ShelfSyncRow? = when (row) {
        is ShelfSyncRow.Shelf -> userShelfQueries.getShelf(row.id).executeAsOneOrNull()?.toRow()
        is ShelfSyncRow.ShelfBook -> userShelfQueries.getShelfBook(row.shelfId, row.bookUuid).executeAsOneOrNull()?.toRow()
        is ShelfSyncRow.Tag -> userShelfQueries.getTag(row.bookUuid, row.tag).executeAsOneOrNull()?.toRow()
        is ShelfSyncRow.SmartShelf -> userShelfQueries.getSmartShelf(row.id).executeAsOneOrNull()?.toRow()
        is ShelfSyncRow.SavedItemTag ->
            userShelfQueries.getSavedItemTag(row.savedItemId, row.tag).executeAsOneOrNull()?.toRow()
    }

    /** A delete goes out through the outbox: the row is gone, so nothing else remembers it. */
    private fun AppDatabase.enqueueDelete(row: ShelfSyncRow) {
        // The same keys as Parrot Cloud's payload (ParrotCloudShelvesSync).
        val payload = buildJsonObject {
            when (row) {
                is ShelfSyncRow.Shelf -> put("shelf_id", row.id)
                is ShelfSyncRow.ShelfBook -> {
                    put("shelf_id", row.shelfId)
                    put("book_uuid", row.bookUuid)
                }
                is ShelfSyncRow.Tag -> {
                    put("book_uuid", row.bookUuid)
                    put("tag", row.tag)
                }
                is ShelfSyncRow.SmartShelf -> put("shelf_id", row.id)
                is ShelfSyncRow.SavedItemTag -> {
                    put("saved_item_id", row.savedItemId)
                    put("tag", row.tag)
                }
            }
            put("updated_at", nowMillis())
        }
        syncOutboxQueries.enqueue(
            SyncOutboxEntry.new(
                entityType = row.entityType,
                entityId = row.entityId,
                operation = SyncOutboxEntry.OPERATION_DELETE,
                payload = payload.toString(),
            ),
        )
    }

    override suspend fun clearAllData() {
        databaseManager.write { userShelfQueries.deleteAllShelfData() }
    }
}

private fun User_shelf.toRow() = ShelfSyncRow.Shelf(id, name, position, created_at, updated_at)

private fun User_shelf_book.toRow() = ShelfSyncRow.ShelfBook(shelf_id, book_uuid, position, added_at, updated_at)

private fun User_book_tag.toRow() = ShelfSyncRow.Tag(book_uuid, tag, added_at, updated_at)

private fun User_smart_shelf.toRow() =
    ShelfSyncRow.SmartShelf(id, name, position, match_all != 0L, rules_json, created_at, updated_at)

private fun Saved_item_tag.toRow() = ShelfSyncRow.SavedItemTag(saved_item_id, tag, added_at, updated_at)

private fun Boolean.toLong() = if (this) 1L else 0L

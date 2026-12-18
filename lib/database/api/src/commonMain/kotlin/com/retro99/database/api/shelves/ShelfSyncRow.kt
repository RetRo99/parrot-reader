package com.retro99.database.api.shelves

import com.retro99.database.api.sync.SyncOutboxEntry

/**
 * A shelf, a book on a shelf, a book's tag, a smart shelf or a saved item's tag, as it syncs with
 * Parrot Cloud. Times are epoch ms. [entityId] is the row's key there: the shelf id,
 * "shelfId:bookUuid", "bookUuid:lowercase tag", the smart shelf id, or "savedItemId:lowercase tag".
 */
sealed interface ShelfSyncRow {
    val entityType: String
    val entityId: String
    val updatedAt: Long

    data class Shelf(
        val id: String,
        val name: String,
        val position: Long,
        val createdAt: Long,
        override val updatedAt: Long,
    ) : ShelfSyncRow {
        override val entityType get() = SyncOutboxEntry.ENTITY_TYPE_USER_SHELF
        override val entityId get() = id
    }

    data class ShelfBook(
        val shelfId: String,
        val bookUuid: String,
        val position: Long,
        val addedAt: Long,
        override val updatedAt: Long,
    ) : ShelfSyncRow {
        override val entityType get() = SyncOutboxEntry.ENTITY_TYPE_USER_SHELF_BOOK
        override val entityId get() = "$shelfId:$bookUuid"
    }

    data class Tag(
        val bookUuid: String,
        val tag: String,
        val addedAt: Long,
        override val updatedAt: Long,
    ) : ShelfSyncRow {
        override val entityType get() = SyncOutboxEntry.ENTITY_TYPE_USER_BOOK_TAG

        // Tags match without case, as the local table does.
        override val entityId get() = "$bookUuid:${tag.lowercase()}"
    }

    /** [rulesJson] is `{"v":1,"rules":[...]}`, kept as text so an older app passes it on unchanged. */
    data class SmartShelf(
        val id: String,
        val name: String,
        val position: Long,
        val matchAll: Boolean,
        val rulesJson: String,
        val createdAt: Long,
        override val updatedAt: Long,
    ) : ShelfSyncRow {
        override val entityType get() = SyncOutboxEntry.ENTITY_TYPE_USER_SMART_SHELF
        override val entityId get() = id
    }

    data class SavedItemTag(
        val savedItemId: String,
        val tag: String,
        val addedAt: Long,
        override val updatedAt: Long,
    ) : ShelfSyncRow {
        override val entityType get() = SyncOutboxEntry.ENTITY_TYPE_USER_SAVED_ITEM_TAG
        override val entityId get() = "$savedItemId:${tag.lowercase()}"
    }
}

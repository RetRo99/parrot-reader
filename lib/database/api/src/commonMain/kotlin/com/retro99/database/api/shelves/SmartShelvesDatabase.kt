package com.retro99.database.api.shelves

import kotlinx.coroutines.flow.Flow

/** A smart shelf: a named rule filter. [rulesJson] is `{"v":1,"rules":[...]}`. */
data class SmartShelfEntity(val id: String, val name: String, val matchAll: Boolean, val rulesJson: String)

/**
 * Smart shelves, per profile, in the shelves database. They sync through Parrot Cloud as
 * [ShelfSyncRow.SmartShelf] (the sync calls are [UserShelvesDatabase]'s).
 */
interface SmartShelvesDatabase {
    fun observeSmartShelves(): Flow<List<SmartShelfEntity>>

    /** Returns the new smart shelf's id. */
    suspend fun createSmartShelf(name: String, matchAll: Boolean, rulesJson: String): String
    suspend fun updateSmartShelf(id: String, name: String, matchAll: Boolean, rulesJson: String)
    suspend fun deleteSmartShelf(id: String)
}

/**
 * Tags on saved highlights and notes, separate from book tags. Case-insensitive unique per item;
 * they sync through Parrot Cloud as [ShelfSyncRow.SavedItemTag].
 */
interface SavedItemTagsDatabase {
    /** Saved item id to its tags, in the order they were added. */
    fun observeSavedItemTags(): Flow<Map<String, List<String>>>
    suspend fun addSavedItemTag(savedItemId: String, tag: String)
    suspend fun removeSavedItemTag(savedItemId: String, tag: String)

    /** Every tag of the item (it was deleted); each goes to the other devices as a delete. */
    suspend fun removeAllSavedItemTags(savedItemId: String)
}

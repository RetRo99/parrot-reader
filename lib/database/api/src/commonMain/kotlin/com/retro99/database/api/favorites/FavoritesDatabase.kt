package com.retro99.database.api.favorites

import com.retro99.database.api.DataClearable
import kotlinx.coroutines.flow.Flow

/**
 * Database interface for favorites-related operations.
 */
interface FavoritesDatabase : DataClearable {

    suspend fun addFavorite(bookUuid: String)

    suspend fun removeFavorite(bookUuid: String)

    /**
     * Makes [bookUuid] a favorite or not ([favorite]) only while it is [expected] now (or already [favorite]), checked and written in
     * one step: a sync pass must not undo a toggle made here after it read. False: it changed meanwhile, nothing was written.
     * shortcut: this default checks and writes in two steps; the real database does it in one transaction.
     */
    suspend fun setFavoriteIf(bookUuid: String, expected: Boolean, favorite: Boolean): Boolean {
        val now = isFavorite(bookUuid)
        if (now == favorite) return true
        if (now != expected) return false
        if (favorite) addFavorite(bookUuid) else removeFavorite(bookUuid)
        return true
    }

    suspend fun isFavorite(bookUuid: String): Boolean

    fun observeFavorite(bookUuid: String): Flow<Boolean>

    suspend fun getAllFavoriteBookUuids(): List<String>

    fun observeAllFavorites(): Flow<List<String>>

    override suspend fun clearAllData()
}


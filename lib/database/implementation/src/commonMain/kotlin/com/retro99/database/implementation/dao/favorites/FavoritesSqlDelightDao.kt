package com.retro99.database.implementation.dao.favorites

import com.retro99.database.implementation.dao.library.bookWriteTarget
import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import app.cash.sqldelight.coroutines.mapToOne
import com.retro99.base.nowMillis
import com.retro99.database.implementation.DatabaseManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * SQLDelight DAO for favorites table operations.
 */
internal class FavoritesSqlDelightDao(
    private val databaseManager: DatabaseManager,
) {
    private val favoriteQueries get() = databaseManager.getDatabase().favoriteQueries

    suspend fun insertFavorite(bookUuid: String) {
        databaseManager.write {
            val id = bookWriteTarget(bookUuid) ?: return@write
            favoriteQueries.insertFavorite(id, nowMillis().toString())
        }
    }

    suspend fun deleteFavorite(bookUuid: String) {
        databaseManager.write {
            favoriteQueries.deleteFavorite(bookWriteTarget(bookUuid) ?: return@write)
        }
    }

    suspend fun setFavoriteIf(bookUuid: String, expected: Boolean, favorite: Boolean): Boolean =
        databaseManager.write {
            favoriteQueries.transactionWithResult {
                // A book renamed or deleted under an open reader (QA-BUG-1109): nothing to change, and nothing left to disagree about.
                val id = bookWriteTarget(bookUuid) ?: return@transactionWithResult true
                val now = favoriteQueries.isFavorite(id).executeAsOne() > 0
                when {
                    now == favorite -> true
                    now != expected -> false
                    else -> {
                        if (favorite) favoriteQueries.insertFavorite(id, nowMillis().toString()) else favoriteQueries.deleteFavorite(id)
                        true
                    }
                }
            }
        }

    suspend fun isFavorite(bookUuid: String): Boolean {
        return databaseManager.read {
            favoriteQueries.isFavorite(bookUuid).executeAsOne() > 0
        }
    }

    fun observeFavorite(bookUuid: String): Flow<Boolean> {
        return databaseManager.observe { favoriteQueries.isFavorite(bookUuid).asFlow().mapToOne(Dispatchers.IO) }
            .map { count -> count > 0 }
    }

    suspend fun getAllFavorites(): List<String> {
        return databaseManager.read {
            favoriteQueries.getAllFavorites().executeAsList()
        }
    }

    fun observeAllFavorites(): Flow<List<String>> {
        return databaseManager.observe { favoriteQueries.getAllFavorites().asFlow().mapToList(Dispatchers.IO) }
    }

    suspend fun deleteAllFavorites() {
        databaseManager.write {
            favoriteQueries.deleteAllFavorites()
        }
    }
}


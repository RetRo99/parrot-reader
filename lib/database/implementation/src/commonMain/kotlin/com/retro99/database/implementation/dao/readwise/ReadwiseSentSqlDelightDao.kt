package com.retro99.database.implementation.dao.readwise

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import com.retro99.database.api.readwise.ReadwiseSentDatabase
import com.retro99.database.implementation.DatabaseManager
import com.retro99.database.implementation.dao.library.writeForLibraryKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

internal class ReadwiseSentSqlDelightDao(
    private val databaseManager: DatabaseManager,
) : ReadwiseSentDatabase {
    override fun observeSent(): Flow<Map<String, String>> = databaseManager.observe {
        readwiseSentQueries.selectSent().asFlow().mapToList(Dispatchers.IO)
            .map { rows -> rows.associate { row -> row.highlight_id to row.book_key } }
    }

    override suspend fun markSent(sent: Map<String, String>, sentAtMillis: Long) {
        databaseManager.write {
            transaction {
                sent.forEach { (id, bookKey) -> writeForLibraryKey(bookKey) { readwiseSentQueries.insertSent(id, bookKey, sentAtMillis) } }
            }
        }
    }
}

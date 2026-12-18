package com.retro99.database.implementation.dao.books

import com.retro99.database.implementation.dao.library.bookWriteTarget
import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import com.retro99.database.api.books.BookLengthDatabase
import com.retro99.database.api.books.BookLengthEntity
import com.retro99.database.implementation.DatabaseManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

internal class BookLengthSqlDelightDao(
    private val databaseManager: DatabaseManager,
) : BookLengthDatabase {
    override fun observeAll(): Flow<List<BookLengthEntity>> = databaseManager.observe {
        bookLengthQueries.selectAll().asFlow().mapToList(Dispatchers.IO).map { rows ->
            rows.map { row -> BookLengthEntity(row.book_uuid, row.words, row.back_matter_words, row.pages?.toInt(), row.measured_at, row.positions?.toInt()) }
        }
    }

    override suspend fun upsert(length: BookLengthEntity) {
        databaseManager.write {
            val bookId = bookWriteTarget(length.bookUuid) ?: return@write
            val pages = length.pages?.toLong()
            val positions = length.positions?.takeIf { length.words == null && pages == null }?.toLong()
            transaction {
                bookLengthQueries.insertLength(bookId, length.words, length.backMatterWords, pages, length.measuredAtMillis)
                if (positions == null) {
                    bookLengthQueries.updateLength(length.words, length.backMatterWords, pages, length.measuredAtMillis, bookId)
                } else {
                    bookLengthQueries.replaceLengthWithPositions(positions, length.measuredAtMillis, bookId)
                }
            }
        }
    }

    override suspend fun setPositions(bookUuid: String, positions: Int, measuredAtMillis: Long) {
        databaseManager.write {
            val bookId = bookWriteTarget(bookUuid) ?: return@write
            bookLengthQueries.insertPositions(bookId, measuredAtMillis, positions.toLong())
            bookLengthQueries.updatePositions(positions.toLong(), bookId)
        }
    }

    override suspend fun delete(bookUuid: String) {
        databaseManager.write { bookLengthQueries.deleteLength(bookUuid) }
    }
}

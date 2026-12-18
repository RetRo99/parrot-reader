package com.retro99.books.data

import com.retro99.base.nowMillis
import com.retro99.books.domain.BookLength
import com.retro99.books.domain.BookLengthsRepository
import com.retro99.database.api.books.BookLengthDatabase
import com.retro99.database.api.books.BookLengthEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

/** The reader's counts in the local book_length table; nothing here reaches a server. */
@Single(binds = [BookLengthsRepository::class])
internal class BookLengthsDataRepository(
    @Provided private val database: BookLengthDatabase,
) : BookLengthsRepository {

    override fun observeAll(): Flow<Map<String, BookLength>> = database.observeAll()
        .map { rows -> rows.associate { it.bookUuid to BookLength(it.words, it.backMatterWords, it.pages, it.positions) } }
        .distinctUntilChanged()

    override suspend fun save(bookUuid: String, length: BookLength) {
        database.upsert(
            BookLengthEntity(bookUuid, length.words, length.backMatterWords, length.pages, nowMillis(), length.positions),
        )
    }

    override suspend fun savePositions(bookUuid: String, positions: Int) = database.setPositions(bookUuid, positions, nowMillis())

    override suspend fun delete(bookUuid: String) = database.delete(bookUuid)
}

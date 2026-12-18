package com.retro99.reader.domain.fakes

import com.retro99.books.domain.BookLength
import com.retro99.books.domain.BookLengthsRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow

/** Counted lengths by book uuid, as the reader stores them. */
class FakeBookLengths(lengths: Map<String, BookLength> = emptyMap()) : BookLengthsRepository {
    val lengths = MutableStateFlow(lengths)
    override fun observeAll(): Flow<Map<String, BookLength>> = lengths
    override suspend fun save(bookUuid: String, length: BookLength) {
        val old = lengths.value[bookUuid]
        lengths.value += bookUuid to length.copy(
            positions = length.positions?.takeIf { length.words == null && length.pages == null }
                ?: old?.positions?.takeIf { old.words == null || old.words == length.words },
        )
    }
    override suspend fun savePositions(bookUuid: String, positions: Int) {
        lengths.value += bookUuid to (lengths.value[bookUuid] ?: BookLength()).copy(positions = positions)
    }
    override suspend fun delete(bookUuid: String) { lengths.value -= bookUuid }
}

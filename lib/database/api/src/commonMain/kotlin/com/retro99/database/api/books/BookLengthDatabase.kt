package com.retro99.database.api.books

import kotlinx.coroutines.flow.Flow

/** A copy's counted length ([words], of them [backMatterWords] after the story, or [pages]). */
data class BookLengthEntity(
    val bookUuid: String,
    val words: Long?,
    val backMatterWords: Long,
    val pages: Int?,
    val measuredAtMillis: Long,
    /** The reader's Readium position count (its page count); null before the reader counted. */
    val positions: Int? = null,
)

/** Each copy's length as the reader counted it on this device. Local only; not synced, not a DataClearable. */
interface BookLengthDatabase {
    fun observeAll(): Flow<List<BookLengthEntity>>

    /**
     * Replaces the copy's measured length. For a words or pages measurement, the stored position count
     * stays unless the word total changed. A positions-only measurement replaces the previous length.
     */
    suspend fun upsert(length: BookLengthEntity)

    /** Sets only the copy's page count, in one statement; the rest of its row is left as it is. */
    suspend fun setPositions(bookUuid: String, positions: Int, measuredAtMillis: Long)

    /** Removes the copy's row, if any. */
    suspend fun delete(bookUuid: String)
}

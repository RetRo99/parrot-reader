package com.retro99.statistics.domain

import com.retro99.base.result.AppResult
import com.retro99.base.result.CompletableResult
import com.retro99.statistics.domain.model.BookReadingStatsDomainModel
import com.retro99.statistics.domain.model.ReadingSessionDomainModel
import com.retro99.statistics.domain.model.ReadingStatisticsDomainModel
import com.retro99.statistics.domain.model.ReadingStreakDomainModel

/**
 * Repository interface for reading statistics operations.
 */
interface StatisticsRepository {

    /**
     * Saves a new reading session.
     */
    suspend fun saveReadingSession(session: ReadingSessionDomainModel): CompletableResult

    /**
     * Gets all reading sessions.
     */
    suspend fun getAllSessions(): AppResult<List<ReadingSessionDomainModel>>

    /**
     * Gets reading sessions for a specific book.
     */
    suspend fun getSessionsByBook(bookUuid: String): AppResult<List<ReadingSessionDomainModel>>

    /** Session and distinct-book counts over all sessions. */
    suspend fun getReadingTotals(): AppResult<ReadingStatisticsDomainModel>

    /**
     * Gets the most read books.
     */
    suspend fun getMostReadBooks(limit: Int): AppResult<List<BookReadingStatsDomainModel>>

    /**
     * Gets the most read books within a specific date range.
     */
    suspend fun getMostReadBooksInDateRange(
        startTime: Long,
        endTime: Long,
        limit: Int,
    ): AppResult<List<BookReadingStatsDomainModel>>

    /**
     * Gets reading streak information.
     */
    suspend fun getReadingStreak(): AppResult<ReadingStreakDomainModel>

    /**
     * Deletes all reading sessions.
     */
    suspend fun clearAllSessions(): CompletableResult
}


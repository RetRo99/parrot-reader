package com.retro99.statistics.data.source

import com.retro99.base.result.AppResult
import com.retro99.base.result.CompletableResult
import com.retro99.statistics.domain.model.BookReadingStatsDomainModel
import com.retro99.statistics.domain.model.ReadingSessionDomainModel

/**
 * Local data source interface for reading statistics.
 */
interface StatisticsLocalSource {

    suspend fun insertSession(session: ReadingSessionDomainModel): CompletableResult

    suspend fun getAllSessions(): AppResult<List<ReadingSessionDomainModel>>

    suspend fun getSessionsByBookUuid(bookUuid: String): AppResult<List<ReadingSessionDomainModel>>

    suspend fun getMostReadBooks(
        startTime: Long,
        endTime: Long,
        limit: Int,
    ): AppResult<List<BookReadingStatsDomainModel>>

    suspend fun deleteAllSessions(): CompletableResult
}


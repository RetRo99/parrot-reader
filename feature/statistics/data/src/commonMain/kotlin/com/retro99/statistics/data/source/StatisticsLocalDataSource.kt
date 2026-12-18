package com.retro99.statistics.data.source

import com.retro99.base.result.AppResult
import com.retro99.base.result.CompletableResult
import com.retro99.base.result.runCatchingAsAppError
import com.retro99.database.api.statistics.ReadingSessionDatabase
import com.retro99.statistics.data.model.toDomain
import com.retro99.statistics.data.model.toLocal
import com.retro99.statistics.domain.model.BookReadingStatsDomainModel
import com.retro99.statistics.domain.model.ReadingSessionDomainModel
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

@Single(binds = [StatisticsLocalSource::class])
internal class StatisticsLocalDataSource(
    @Provided private val database: ReadingSessionDatabase,
) : StatisticsLocalSource {

    override suspend fun insertSession(session: ReadingSessionDomainModel): CompletableResult {
        return runCatchingAsAppError {
            database.insertSession(session.toLocal())
        }
    }

    override suspend fun getAllSessions(): AppResult<List<ReadingSessionDomainModel>> {
        return runCatchingAsAppError {
            database.getAllSessions().map { it.toDomain() }
        }
    }

    override suspend fun getSessionsByBookUuid(
        bookUuid: String,
    ): AppResult<List<ReadingSessionDomainModel>> {
        return runCatchingAsAppError {
            database.getSessionsByBookUuid(bookUuid).map { it.toDomain() }
        }
    }

    override suspend fun getMostReadBooks(
        startTime: Long,
        endTime: Long,
        limit: Int,
    ): AppResult<List<BookReadingStatsDomainModel>> {
        return runCatchingAsAppError {
            database.getMostReadBooks(startTime, endTime, limit).map { it.toDomain(null) }
        }
    }

    override suspend fun deleteAllSessions(): CompletableResult {
        return runCatchingAsAppError {
            database.deleteAllSessions()
        }
    }
}


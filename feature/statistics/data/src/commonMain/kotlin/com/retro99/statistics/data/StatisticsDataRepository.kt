package com.retro99.statistics.data

import com.github.michaelbull.result.map
import com.retro99.base.nowMillis
import com.retro99.base.result.AppResult
import com.retro99.base.result.CompletableResult
import com.retro99.statistics.data.source.StatisticsLocalSource
import com.retro99.statistics.domain.StatisticsRepository
import com.retro99.statistics.domain.StatisticsSessionCalendar
import com.retro99.statistics.domain.model.BookReadingStatsDomainModel
import com.retro99.statistics.domain.model.ReadingSessionDomainModel
import com.retro99.statistics.domain.model.ReadingStatisticsDomainModel
import com.retro99.statistics.domain.model.ReadingStreakDomainModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single
import kotlin.time.Instant

@Single(binds = [StatisticsRepository::class])
internal class StatisticsDataRepository(
    @Provided private val localSource: StatisticsLocalSource,
) : StatisticsRepository {

    // Loads asking at the same time (the screen's totals and overview) share one query.
    private val sessionsQueryScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val sessionsQueryLock = Mutex()
    private var sessionsQuery: Deferred<AppResult<List<ReadingSessionDomainModel>>>? = null

    private suspend fun sessions(): AppResult<List<ReadingSessionDomainModel>> =
        sessionsQueryLock.withLock {
            sessionsQuery?.takeIf { it.isActive }
                ?: sessionsQueryScope.async { localSource.getAllSessions() }.also { sessionsQuery = it }
        }.await()

    // A query started before a write ends must not answer for after it.
    private suspend fun forgetSessionsQuery() = sessionsQueryLock.withLock { sessionsQuery = null }

    override suspend fun saveReadingSession(
        session: ReadingSessionDomainModel,
    ): CompletableResult {
        forgetSessionsQuery()
        return localSource.insertSession(session).also { forgetSessionsQuery() }
    }

    override suspend fun getAllSessions(): AppResult<List<ReadingSessionDomainModel>> = sessions()

    override suspend fun getSessionsByBook(
        bookUuid: String,
    ): AppResult<List<ReadingSessionDomainModel>> {
        return localSource.getSessionsByBookUuid(bookUuid)
    }

    override suspend fun getReadingTotals(): AppResult<ReadingStatisticsDomainModel> =
        sessions().map { sessions ->
            ReadingStatisticsDomainModel(
                totalSessions = sessions.size.toLong(),
                totalBooksRead = sessions.distinctBy { session -> session.bookUuid }.size.toLong(),
            )
        }

    override suspend fun getMostReadBooks(
        limit: Int,
    ): AppResult<List<BookReadingStatsDomainModel>> {
        val now = nowMillis()
        return localSource.getMostReadBooks(0, now, limit)
    }

    override suspend fun getMostReadBooksInDateRange(
        startTime: Long,
        endTime: Long,
        limit: Int,
    ): AppResult<List<BookReadingStatsDomainModel>> {
        return localSource.getMostReadBooks(startTime, endTime, limit)
    }

    override suspend fun getReadingStreak(): AppResult<ReadingStreakDomainModel> {
        val now = nowMillis()
        return calculateStreak(now)
    }

    override suspend fun clearAllSessions(): CompletableResult {
        forgetSessionsQuery()
        return localSource.deleteAllSessions().also { forgetSessionsQuery() }
    }

    private suspend fun calculateStreak(now: Long): AppResult<ReadingStreakDomainModel> {
        val timeZone = TimeZone.currentSystemDefault()
        val today = Instant.fromEpochMilliseconds(now).toLocalDateTime(timeZone).date
        return sessions().map { sessions ->
            StatisticsSessionCalendar.streak(sessions, today, timeZone)
        }
    }
}

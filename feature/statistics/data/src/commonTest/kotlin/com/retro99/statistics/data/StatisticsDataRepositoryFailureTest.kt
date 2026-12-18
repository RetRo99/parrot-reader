package com.retro99.statistics.data

import com.github.michaelbull.result.Err
import com.github.michaelbull.result.Ok
import com.github.michaelbull.result.fold
import com.retro99.base.result.AppError
import com.retro99.base.result.AppResult
import com.retro99.base.result.CompletableResult
import com.retro99.books.domain.model.BookType
import com.retro99.statistics.data.source.StatisticsLocalSource
import com.retro99.statistics.domain.model.BookReadingStatsDomainModel
import com.retro99.statistics.domain.model.ReadingSessionDomainModel
import com.retro99.statistics.domain.model.ReadingStatisticsDomainModel
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class StatisticsDataRepositoryFailureTest {

    @Test
    fun totalsQueryFailureIsPropagatedInsteadOfBecomingZeroStatistics() = runTest {
        val repository = StatisticsDataRepository(
            localSource = FakeStatisticsLocalSource(failAt = Query.ALL_SESSIONS),
        )
        repository.getReadingTotals().fold(
            success = { error("Expected the session query failure to propagate") },
            failure = { assertIs<AppError.DatabaseError>(it) },
        )
    }

    @Test
    fun sessionQueryFailureIsPropagatedInsteadOfBecomingAnEmptyStreak() = runTest {
        val repository = StatisticsDataRepository(
            localSource = FakeStatisticsLocalSource(failAt = Query.ALL_SESSIONS),
        )

        val result = repository.getReadingStreak()

        result.fold(
            success = { error("Expected the session query failure to propagate") },
            failure = { assertIs<AppError.DatabaseError>(it) },
        )
    }

    @Test
    fun validEmptyDataStillProducesGenuineZeroStatistics() = runTest {
        val repository = StatisticsDataRepository(localSource = FakeStatisticsLocalSource())

        val statistics = repository.getReadingTotals().fold(
            success = { it },
            failure = { error("Expected valid empty statistics") },
        )
        assertEquals(ReadingStatisticsDomainModel(totalSessions = 0, totalBooksRead = 0), statistics)
    }

    @Test
    fun totalsCountEverySessionAndEachBookOnce() = runTest {
        fun session(book: String, start: Long) = ReadingSessionDomainModel(
            id = 0, bookUuid = book, bookTitle = book, bookType = BookType.EBOOK,
            startTime = start, endTime = start + 60_000L, durationMs = 60_000L, pagesRead = null,
            startProgression = null, endProgression = null, readingSpeedWpm = 0,
        )
        val repository = StatisticsDataRepository(
            FakeStatisticsLocalSource(sessions = listOf(session("a", 1L), session("a", 2L), session("b", 3L))),
        )
        assertEquals(
            Ok(ReadingStatisticsDomainModel(totalSessions = 3, totalBooksRead = 2)),
            repository.getReadingTotals(),
        )
    }
}

internal enum class Query {
    MOST_BOOKS,
    ALL_SESSIONS,
}

internal class FakeStatisticsLocalSource(
    private val failAt: Query? = null,
    private val sessions: List<ReadingSessionDomainModel> = emptyList(),
) : StatisticsLocalSource {

    private fun <T> result(query: Query, value: T): AppResult<T> =
        if (query == failAt) {
            Err(AppError.DatabaseError(IllegalStateException("synthetic database failure")))
        } else {
            Ok(value)
        }

    override suspend fun insertSession(session: ReadingSessionDomainModel): CompletableResult = Ok(Unit)

    override suspend fun getAllSessions(): AppResult<List<ReadingSessionDomainModel>> =
        result(Query.ALL_SESSIONS, sessions)

    override suspend fun getSessionsByBookUuid(
        bookUuid: String,
    ): AppResult<List<ReadingSessionDomainModel>> = Ok(emptyList())

    override suspend fun getMostReadBooks(
        startTime: Long,
        endTime: Long,
        limit: Int,
    ): AppResult<List<BookReadingStatsDomainModel>> = result(Query.MOST_BOOKS, emptyList())

    override suspend fun deleteAllSessions(): CompletableResult = Ok(Unit)
}

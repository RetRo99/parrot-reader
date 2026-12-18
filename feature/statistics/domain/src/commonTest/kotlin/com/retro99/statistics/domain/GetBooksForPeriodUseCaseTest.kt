package com.retro99.statistics.domain

import com.github.michaelbull.result.Ok
import com.github.michaelbull.result.getOrElse
import com.retro99.base.result.AppResult
import com.retro99.base.result.CompletableResult
import com.retro99.books.domain.model.BookType
import com.retro99.statistics.domain.model.BookReadingStatsDomainModel
import com.retro99.statistics.domain.model.ReadingSessionDomainModel
import com.retro99.statistics.domain.model.ReadingStatisticsDomainModel
import com.retro99.statistics.domain.model.ReadingStreakDomainModel
import com.retro99.statistics.domain.model.StatisticsPeriod
import com.retro99.statistics.domain.model.StatisticsRange
import com.retro99.statistics.domain.usecase.GetBooksForPeriodUseCase
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Clock
import kotlin.time.Instant

class GetBooksForPeriodUseCaseTest {

    private val timeZone = TimeZone.UTC
    private val minute = 60_000L
    // Sunday 25 October 2026, afternoon.
    private val today = LocalDate(2026, 10, 25)
    private val clock = object : Clock {
        override fun now(): Instant = LocalDateTime(2026, 10, 25, 14, 0).toInstant(timeZone)
    }

    private fun session(book: String, at: LocalDateTime, minutes: Long): ReadingSessionDomainModel {
        val start = at.toInstant(timeZone).toEpochMilliseconds()
        return ReadingSessionDomainModel(
            id = 0,
            bookUuid = book,
            bookTitle = book,
            bookType = BookType.EBOOK,
            startTime = start,
            endTime = start + minutes * minute,
            durationMs = minutes * minute,
            pagesRead = null,
            startProgression = null,
            endProgression = null,
            readingSpeedWpm = 0,
        )
    }

    private val sessions = listOf(
        // Last month, but within a month of today: the old rolling month counted it.
        session("a", LocalDateTime(2026, 9, 28, 12, 0), 5),
        session("a", LocalDateTime(2026, 10, 1, 0, 0), 7),
        // Last week (Monday start), this month.
        session("b", LocalDateTime(2026, 10, 18, 23, 59), 11),
        session("b", LocalDateTime(2026, 10, 19, 0, 0), 13),
        // Later today: the tiles count it.
        session("c", LocalDateTime(2026, 10, 25, 23, 30), 17),
    )

    private suspend fun listed(period: StatisticsPeriod): Long {
        val books = GetBooksForPeriodUseCase(SessionRows(sessions))(period, DayOfWeek.MONDAY, timeZone, clock)
            .getOrElse { error("$it") }
        return books.sumOf { book -> book.totalDurationMs }
    }

    private fun overview(range: StatisticsRange) =
        StatisticsOverviewCalculator.calculate(sessions, range, today, timeZone, DayOfWeek.MONDAY)

    @Test
    fun `the month list holds the same sessions as the This month tile`() = runTest {
        assertEquals(overview(StatisticsRange.MONTH).monthMs, listed(StatisticsPeriod.MONTH))
        assertEquals((7 + 11 + 13 + 17) * minute, listed(StatisticsPeriod.MONTH))
    }

    @Test
    fun `the week list holds the calendar week of the first day of week`() = runTest {
        assertEquals(overview(StatisticsRange.WEEK).totalMs, listed(StatisticsPeriod.WEEK))
        assertEquals((13 + 17) * minute, listed(StatisticsPeriod.WEEK))
    }

    @Test
    fun `the today and total lists match their tiles`() = runTest {
        assertEquals(overview(StatisticsRange.ALL_TIME).todayMs, listed(StatisticsPeriod.TODAY))
        assertEquals(overview(StatisticsRange.ALL_TIME).allTimeMs, listed(StatisticsPeriod.TOTAL))
    }

    @Test
    fun `every book of the period is listed`() = runTest {
        val many = (1..30).map { index -> session("book$index", LocalDateTime(2026, 10, 2, 10, 0), 1) }
        val books = GetBooksForPeriodUseCase(SessionRows(many))(StatisticsPeriod.MONTH, DayOfWeek.MONDAY, timeZone, clock)
            .getOrElse { error("$it") }
        assertEquals(30, books.size)
    }

    /** Groups rows like the getMostReadBooks query: start_time in [start, end], by book. */
    private class SessionRows(private val rows: List<ReadingSessionDomainModel>) : StatisticsRepository {
        override suspend fun getMostReadBooksInDateRange(
            startTime: Long,
            endTime: Long,
            limit: Int,
        ): AppResult<List<BookReadingStatsDomainModel>> = Ok(
            rows.filter { row -> row.startTime in startTime..endTime }
                .groupBy { row -> row.bookUuid }
                .map { (book, bookRows) ->
                    BookReadingStatsDomainModel(book, book, null, bookRows.sumOf { it.durationMs }, bookRows.size.toLong())
                }
                .sortedByDescending { book -> book.totalDurationMs }
                .take(limit),
        )

        override suspend fun saveReadingSession(session: ReadingSessionDomainModel): CompletableResult = unused()
        override suspend fun getAllSessions(): AppResult<List<ReadingSessionDomainModel>> = unused()
        override suspend fun getSessionsByBook(bookUuid: String): AppResult<List<ReadingSessionDomainModel>> = unused()
        override suspend fun getMostReadBooks(limit: Int): AppResult<List<BookReadingStatsDomainModel>> = unused()
        override suspend fun getReadingStreak(): AppResult<ReadingStreakDomainModel> = unused()
        override suspend fun clearAllSessions(): CompletableResult = unused()
        override suspend fun getReadingTotals(): AppResult<ReadingStatisticsDomainModel> = unused()

        private fun unused(): Nothing = error("not used here")
    }
}

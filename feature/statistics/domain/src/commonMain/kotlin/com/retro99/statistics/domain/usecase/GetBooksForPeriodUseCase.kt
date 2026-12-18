package com.retro99.statistics.domain.usecase

import com.retro99.base.result.AppResult
import com.retro99.statistics.domain.StatisticsOverviewCalculator
import com.retro99.statistics.domain.StatisticsRepository
import com.retro99.statistics.domain.model.BookReadingStatsDomainModel
import com.retro99.statistics.domain.model.StatisticsPeriod
import com.retro99.statistics.domain.model.StatisticsRange
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import org.koin.core.annotation.Factory
import org.koin.core.annotation.Provided
import kotlin.time.Clock

/**
 * The books read in a period, most read first: the same calendar days and sessions as the
 * period's tile ([StatisticsOverviewCalculator.bounds]), every book of them.
 */
@Factory
class GetBooksForPeriodUseCase(
    @Provided private val repository: StatisticsRepository,
) {
    suspend operator fun invoke(
        period: StatisticsPeriod,
        firstDayOfWeek: DayOfWeek,
        timeZone: TimeZone = TimeZone.currentSystemDefault(),
        clock: Clock = Clock.System,
    ): AppResult<List<BookReadingStatsDomainModel>> {
        val today = clock.now().toLocalDateTime(timeZone).date
        val days = when (period) {
            StatisticsPeriod.TODAY -> today to today
            StatisticsPeriod.WEEK -> StatisticsOverviewCalculator.bounds(StatisticsRange.WEEK, today, firstDayOfWeek)
            StatisticsPeriod.MONTH -> StatisticsOverviewCalculator.bounds(StatisticsRange.MONTH, today, firstDayOfWeek)
            StatisticsPeriod.TOTAL -> null
        }
        // A session belongs to the local day it started on, as in the tiles.
        fun startOf(day: LocalDate) = day.atStartOfDayIn(timeZone).toEpochMilliseconds()
        return repository.getMostReadBooksInDateRange(
            startTime = days?.let { startOf(it.first) } ?: 0L,
            endTime = days?.let { startOf(it.second.plus(1, DateTimeUnit.DAY)) - 1 } ?: Long.MAX_VALUE,
            // The tile counts every book, so the list shows every book (it scrolls).
            limit = Int.MAX_VALUE,
        )
    }
}

package com.retro99.statistics.ui

import com.retro99.base.ui.IntentDispatcher
import com.retro99.base.ui.compose.TextWrapper
import com.retro99.base.ui.testing.Shot
import com.retro99.books.domain.model.BookType
import com.retro99.statistics.domain.ReadingGoalsCalculator
import com.retro99.statistics.domain.StatisticsOverviewCalculator
import com.retro99.statistics.domain.model.ReadingGoals
import com.retro99.statistics.domain.model.ReadingSessionDomainModel
import com.retro99.statistics.domain.model.StatisticsPeriod
import com.retro99.statistics.domain.model.StatisticsRange
import com.retro99.statistics.ui.model.BookReadingStatsUiModel
import com.retro99.statistics.ui.model.ReadingStatisticsUiModel
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private const val MINUTE = 60_000L

/** A week with reading on Monday to Thursday (a four-day streak) and two books finished. */
private val sampleSessions: List<ReadingSessionDomainModel> = listOf(
    Triple(12, 25L, "pride"), Triple(13, 48L, "pride"), Triple(14, 15L, "emma"),
    Triple(14, 32L, "pride"), Triple(15, 61L, "emma"), Triple(8, 20L, "emma"),
).mapIndexed { index, (day, minutes, book) ->
    // 07:00 and 20:00 UTC so the reading-rhythm card has more than one hour band.
    val start = LocalDate(2026, 10, day).atStartOfDayIn(TimeZone.UTC).toEpochMilliseconds() +
        (if (index % 2 == 0) 7L else 20L) * 60 * MINUTE
    ReadingSessionDomainModel(
        id = index + 1L, bookUuid = book, bookTitle = book, bookType = BookType.EBOOK,
        startTime = start, endTime = start + minutes * MINUTE, durationMs = minutes * MINUTE,
        pagesRead = null, startProgression = null, endProgression = null, readingSpeedWpm = 250,
    )
}

private val sampleBooks = listOf(
    BookReadingStatsUiModel("pride", "Pride and Prejudice", null, 105 * MINUTE, TextWrapper.Text("1h 45m"), 3),
    BookReadingStatsUiModel("emma", "Emma", null, 96 * MINUTE, TextWrapper.Text("1h 36m"), 3),
)

/** Statistics with reading data on today's layout (Run 4, 3b). */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class StatisticsWideScreenshotTest(private val shot: Shot) {
    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun shots() = Shot.entries.map { arrayOf<Any>(it) }
    }

    @Test
    fun statisticsWithData() = shot.capture("StatisticsWithData") {
        StatisticsScreenContent(
            viewState = StatisticsViewState(
                statistics = ReadingStatisticsUiModel(
                    totalSessions = sampleSessions.size.toLong(),
                    totalBooksRead = 2,
                ),
                isLoading = false,
                overview = StatisticsOverviewCalculator.calculate(
                    sessions = sampleSessions,
                    range = StatisticsRange.WEEK,
                    today = LocalDate(2026, 10, 15),
                    timeZone = TimeZone.UTC,
                    firstDayOfWeek = DayOfWeek.MONDAY,
                ).copy(
                    goals = ReadingGoalsCalculator.progress(
                        goals = ReadingGoals(dailyMinutes = 30, booksPerYear = 12),
                        sessions = sampleSessions,
                        today = LocalDate(2026, 10, 15),
                        timeZone = TimeZone.UTC,
                        firstDayOfWeek = DayOfWeek.MONDAY,
                    ),
                ),
            ),
            intentDispatcher = IntentDispatcher {},
            showBack = true, // a page inside You
        )
    }
}

/** The two detail sheets alone on the theme background, phone and desktop (Run 4, 3b). */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class StatisticsSheetScreenshotTest(private val shot: Shot) {
    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun shots() = listOf(Shot.PhoneNight, Shot.DesktopNight).map { arrayOf<Any>(it) }
    }

    @Test
    fun booksReadSheet() = shot.capture("BooksReadSheet") {
        BooksReadDetailBottomSheet(
            booksReadDetailState = BooksReadDetailState(books = sampleBooks),
            onDismiss = {},
            onRetry = {},
        )
    }

    @Test
    fun statisticsDetailSheet() = shot.capture("StatisticsDetailSheet") {
        StatisticsDetailBottomSheet(
            detailState = StatisticsDetailState(period = StatisticsPeriod.WEEK, books = sampleBooks),
            onDismiss = {},
            onRetry = {},
        )
    }
}

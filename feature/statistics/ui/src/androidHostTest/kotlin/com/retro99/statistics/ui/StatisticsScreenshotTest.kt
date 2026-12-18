package com.retro99.statistics.ui

import com.retro99.base.ui.IntentDispatcher
import com.retro99.base.ui.compose.TextWrapper
import com.retro99.base.ui.testing.Shot
import com.retro99.statistics.domain.StatisticsOverviewCalculator
import com.retro99.statistics.domain.model.StatisticsRange
import com.retro99.statistics.ui.model.ReadingStatisticsUiModel
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Statistics with an empty week, as it is today (plan 3c, screen 6). */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class StatisticsScreenshotTest(private val shot: Shot) {
    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun shots() = Shot.entries.map { arrayOf<Any>(it) }
    }

    @Test
    fun statisticsEmptyWeek() = shot.capture("Statistics") {
        val noTime = TextWrapper.Text("0m")
        StatisticsScreenContent(
            viewState = StatisticsViewState(
                statistics = ReadingStatisticsUiModel(
                    totalSessions = 0,
                    totalBooksRead = 0,
                ),
                isLoading = false,
                overview = StatisticsOverviewCalculator.calculate(
                    sessions = emptyList(),
                    range = StatisticsRange.WEEK,
                    today = LocalDate(2026, 10, 15),
                    timeZone = TimeZone.UTC,
                    firstDayOfWeek = DayOfWeek.MONDAY,
                ),
            ),
            intentDispatcher = IntentDispatcher {},
            showBack = true, // Statistics is a page inside You: Back returns there
        )
    }
}

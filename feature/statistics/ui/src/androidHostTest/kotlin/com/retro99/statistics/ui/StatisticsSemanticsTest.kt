package com.retro99.statistics.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onParent
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.sp
import com.retro99.base.ui.IntentDispatcher
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.base.ui.compose.TextWrapper
import com.retro99.books.domain.model.BookType
import com.retro99.statistics.domain.StatisticsOverviewCalculator
import com.retro99.statistics.domain.model.ReadingGoals
import com.retro99.statistics.domain.model.ReadingGoalsProgress
import com.retro99.statistics.domain.model.ReadingRhythm
import com.retro99.statistics.domain.model.ReadingSessionDomainModel
import com.retro99.statistics.domain.model.StatisticsRange
import com.retro99.statistics.domain.model.TimeOfDay
import com.retro99.statistics.domain.model.WeekdayAverage
import com.retro99.statistics.ui.model.ReadingSessionUiModel
import com.retro99.statistics.ui.model.ReadingStatisticsUiModel
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import org.junit.Rule
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** What TalkBack reads on Statistics: heading, period state, times in words, read days. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h2000dp-port-xxhdpi")
class StatisticsSemanticsTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<ComponentActivity>()

    // Monday Oct 12, 2026: 25 minutes; Thursday Oct 15 (today): 61 minutes.
    private val sessions = listOf(12 to 25L, 15 to 61L).mapIndexed { i, (day, minutes) ->
        val start = LocalDate(2026, 10, day).atStartOfDayIn(TimeZone.UTC).toEpochMilliseconds()
        ReadingSessionDomainModel(i + 1L, "b", "Book", BookType.EBOOK, start, start + minutes * 60_000, minutes * 60_000, null, null, null, 250)
    }

    private fun show(
        sessions: List<ReadingSessionDomainModel> = this.sessions,
        compactIphone: Boolean = false,
        range: StatisticsRange = StatisticsRange.WEEK,
        mode: EmberMode = EmberMode.Night,
    ) {
        val selectedBucket = mutableStateOf<Int?>(null)
        compose.setContent {
            ParrotTheme(mode) {
                StatisticsScreenContent(
                    viewState = StatisticsViewState(
                        statistics = ReadingStatisticsUiModel(2, 1),
                        isLoading = false,
                        range = range,
                        selectedBucketIndex = selectedBucket.value,
                        overview = StatisticsOverviewCalculator.calculate(
                            sessions = sessions,
                            range = range,
                            today = LocalDate(2026, 10, 15),
                            timeZone = TimeZone.UTC,
                            firstDayOfWeek = DayOfWeek.MONDAY,
                        ),
                    ),
                    intentDispatcher = IntentDispatcher {
                        if (it is StatisticsIntent.OnBucketSelected) selectedBucket.value = it.index
                    },
                    showBack = false,
                    compactIphone = compactIphone,
                )
            }
        }
    }

    @Test
    fun compactIphoneStatisticsShowsReadingDataBeforeTheGoalPrompt() {
        show(compactIphone = true)
        val chart = compose.onNodeWithText("READING TIME", useUnmergedTree = true).getBoundsInRoot()
        val goal = compose.onNodeWithText("Set a reading goal", useUnmergedTree = true).getBoundsInRoot()
        assertTrue("goal $goal precedes the chart $chart", goal.top > chart.bottom)
    }

    @Test
    fun compactIphoneWeekShowsTooltipOnlyAfterSelectingADay() = checkTooltipRequiresSelection(StatisticsRange.WEEK)

    @Test
    fun compactIphoneMonthShowsTooltipOnlyAfterSelectingADay() = checkTooltipRequiresSelection(StatisticsRange.MONTH)

    private fun checkTooltipRequiresSelection(range: StatisticsRange) {
        show(sessions = sessions.takeLast(1), compactIphone = true, range = range)
        val tooltip = compose.onNodeWithText("Thu, Oct 15 · 1h 1m", useUnmergedTree = true)
        val bar = compose.onNode(hasContentDescription("Thursday, Oct 15, 1 hour 1 minute read"))
        bar.assertIsNotSelected()
        tooltip.assertDoesNotExist()
        bar.performClick().assertIsSelected()
        tooltip.assertExists()
    }

    @Test
    fun einkStatisticsLabelsAreAtLeast13Sp() {
        show(mode = EmberMode.Eink)
        assertLabelsAtLeast13Sp("F", "Avg. session", "Thu, Oct 15 · 1h 1m")
    }

    @Test
    fun einkRhythmAndGoalLabelsAreAtLeast13Sp() {
        compose.setContent {
            ParrotTheme(EmberMode.Eink) {
                Column {
                    ReadingRhythmCard(
                        ReadingRhythm(
                            weekdayAverages = DayOfWeek.entries.map { WeekdayAverage(it, 6 * 60_000L) },
                            topWeekday = DayOfWeek.MONDAY,
                            timeOfDayMs = mapOf(TimeOfDay.MORNING to 6 * 60_000L),
                            topTimeOfDay = TimeOfDay.MORNING,
                            readDaysInWindow = 7,
                        ),
                    )
                    ReadingGoalsCard(
                        progress = ReadingGoalsProgress(ReadingGoals(dailyMinutes = 90), 6 * 60_000L, 0, 0, 2026, false),
                        onEdit = {},
                    )
                }
            }
        }
        assertLabelsAtLeast13Sp("Morning", "6–12", "of 90 min")
    }

    private fun assertLabelsAtLeast13Sp(vararg labels: String) {
        for (label in labels) {
            val nodes = compose.onAllNodesWithText(label, useUnmergedTree = true).fetchSemanticsNodes()
            assertTrue("Missing label: $label", nodes.isNotEmpty())
            for (node in nodes) {
                val layouts = mutableListOf<TextLayoutResult>()
                node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
                val size = layouts.single().layoutInput.style.fontSize
                assertTrue("$label is $size", size >= 13.sp)
            }
        }
    }

    @Test
    fun titleIsAHeadingAndPeriodsAreRadioButtonsInAGroup() {
        show()
        compose.onNode(hasText("Statistics")).assert(isHeading())
        val isRadio = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton)
        compose.onNode(hasText("Week") and isRadio).assertIsSelected()
        compose.onNode(hasText("Month") and isRadio).assertIsNotSelected()
            .onParent().assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.SelectableGroup))
    }

    @Test
    fun readingTimesAreSpokenInWords() {
        show()
        // The Today cell reads "Today, 1 hour 1 minute", not "1h 1m".
        compose.onNode(hasClickAction() and hasContentDescription("Today, 1 hour 1 minute")).assertExists()
        compose.onNode(hasContentDescription("Thursday, Oct 15, 1 hour 1 minute read")).assertIsSelected()
    }

    @Test
    fun eachTileReadsItsNameThenItsValueOnce() {
        show()
        compose.onAllNodes(hasContentDescription("1 hour 1 minute")).assertCountEquals(0)
        compose.onNode(hasClickAction() and hasContentDescription("This month, 1 hour 26 minutes")).assertExists()
        compose.onNode(hasClickAction() and hasContentDescription("Books opened · All time, 1")).assertExists()
        // Two columns: the all-time total and the session count live in the Reading time card, not as cells.
        compose.onAllNodes(hasClickAction() and hasContentDescription("Sessions, 2")).assertCountEquals(0)
        compose.onAllNodes(hasClickAction() and hasContentDescription("All time", substring = true)).assertCountEquals(1)
        compose.onNode(hasContentDescription("Average session, 43 minutes")).assertExists()
        // The labels under the numbers follow the count.
        compose.onNodeWithText("Book opened · All time", useUnmergedTree = true).assertExists()
    }

    @Test
    fun booksOpenedDetailNamesItsAllTimeRange() {
        compose.setContent {
            ParrotTheme(EmberMode.Night) {
                BooksReadDetailBottomSheet(
                    booksReadDetailState = BooksReadDetailState(emptyList(), isLoading = false),
                    onDismiss = {},
                    onRetry = {},
                )
            }
        }
        compose.onNodeWithText("Books opened · All time").assertExists()
    }

    @Test
    fun chartHasAOneSentenceSummary() {
        show()
        compose.onNode(hasContentDescription("Reading time chart, 1 hour 26 minutes in total, most on Thursday, Oct 15")).assertExists()
    }

    @Test
    fun streakHelperSaysOneDay() {
        show()
        compose.onNodeWithText("You've read today — streak: 1 day.").assertExists()
    }

    @Test
    fun noReadingShowsTheHintInsteadOfZeros() {
        show(sessions = emptyList())
        compose.onNodeWithText("No reading activity yet. Open a book and your time, sessions and streaks will appear here.").assertExists()
        compose.onNode(hasContentDescription("Today, ", substring = true)).assertDoesNotExist()
        compose.onNode(hasContentDescription("Books opened", substring = true)).assertDoesNotExist()
    }

    @Test
    fun goalSheetNamesMinutesADayOnce() {
        compose.setContent {
            ParrotTheme(EmberMode.Night) { ReadingGoalsSheet(ReadingGoals(dailyMinutes = 20), 2026, {}, {}) }
        }
        compose.onAllNodesWithText("Minutes a day", substring = true, useUnmergedTree = true).assertCountEquals(1)
        compose.onAllNodesWithText("20 minutes every day", substring = true, useUnmergedTree = true).assertCountEquals(0)
    }

    @Test
    fun goalSheetDoesNotPromiseOtherDevices() {
        compose.setContent {
            ParrotTheme(EmberMode.Night) { ReadingGoalsSheet(ReadingGoals(dailyMinutes = 20), 2026, {}, {}) }
        }
        compose.onAllNodesWithText("Minutes a day", substring = true, useUnmergedTree = true).onFirst().assertExists()
        compose.onNodeWithText("other devices", substring = true, useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun weekStripSaysWhichDaysWereRead() {
        show()
        val state = { value: String -> SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, value) }
        compose.onNode(hasContentDescription("Monday") and state("Read")).assertExists()
        compose.onNode(hasContentDescription("Thursday") and state("Read, Today")).assertExists()
        compose.onNode(hasContentDescription("Tuesday") and SemanticsMatcher.keyNotDefined(SemanticsProperties.StateDescription)).assertExists()
    }

    @Test
    fun streakCalendarSaysWhichDaysWereRead() {
        val overview = StatisticsOverviewCalculator.calculate(
            sessions = sessions,
            range = StatisticsRange.WEEK,
            today = LocalDate(2026, 10, 15),
            timeZone = TimeZone.UTC,
            firstDayOfWeek = DayOfWeek.MONDAY,
        )
        compose.setContent {
            ParrotTheme(EmberMode.Night) { StreakDetailBottomSheet(overview, LocalDate(2026, 10, 1), {}, {}) }
        }
        val state = { value: String -> SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, value) }
        compose.onNode(hasText("12") and state("Read")).assertExists()
        compose.onNode(hasText("15") and state("Read, Today")).assertExists()
        compose.onNode(hasText("13") and SemanticsMatcher.keyNotDefined(SemanticsProperties.StateDescription)).assertExists()
    }

    @Test
    fun sessionDetailTitleIsAHeadingAndEachTileReadsOnce() {
        val session = ReadingSessionUiModel(
            id = 1, bookUuid = "b", bookTitle = "Book", startTime = 0, durationMs = 72 * 60_000L,
            durationFormatted = TextWrapper.Text("1h 12m"), dateFormatted = "", readingSpeedFormatted = TextWrapper.Text(""),
            pagesRead = 14,
        )
        compose.setContent {
            ParrotTheme(EmberMode.Night) { SessionDetailContent(SessionDetailState(session), onBack = {}, onGenerateRecap = {}) }
        }
        compose.onNode(hasText("Reading session")).assert(isHeading())
        // One stop per tile, the time in words: "1 hour 12 minutes, Time read".
        compose.onNode(hasContentDescription("1 hour 12 minutes") and hasText("Time read")).assertExists()
        compose.onNode(hasText("14") and hasText("Pages read")).assertExists()
    }
}

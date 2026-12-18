package com.retro99.books.ui.series

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import com.retro99.analytics.api.Analytics
import com.retro99.analytics.testing.RecordingAnalytics
import com.retro99.base.ui.IntentDispatcher
import com.retro99.base.ui.compose.LocalWindowWidthClass
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.base.ui.compose.WindowWidthClass
import com.retro99.base.result.AppError
import com.retro99.books.domain.BookReadingState
import com.retro99.books.ui.series.detail.SeriesDetailIntent
import com.retro99.books.ui.series.detail.SeriesDetailRow
import com.retro99.books.ui.series.detail.SeriesDetailScreenContent
import com.retro99.books.ui.series.detail.SeriesDetailViewState
import com.retro99.books.ui.series.model.SeriesListUiModel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Web Browse direction B (design/WEB_BROWSE_DESIGN.md), forced on the host as Robolectric is not the web. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1280dp-h800dp-land-mdpi")
class SeriesWebLayoutTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Before
    fun provideAnalytics() {
        startKoin { modules(module { single<Analytics> { RecordingAnalytics() } }) }
    }

    @After
    fun closeKoin() = stopKoin()

    private fun show(state: SeriesListViewState, web: Boolean = true) = compose.setContent {
        ParrotTheme {
            CompositionLocalProvider(LocalWindowWidthClass provides WindowWidthClass.Expanded) {
                if (web) CompositionLocalProvider(LocalWebSite provides true) { Screen(state) } else Screen(state)
            }
        }
    }

    @Composable
    private fun Screen(state: SeriesListViewState) = SeriesListScreenContent(state, IntentDispatcher {})

    private fun bounds(text: String) = compose.onNodeWithText(text).assertIsDisplayed().getUnclippedBoundsInRoot()

    @Test
    fun wideWebHasTitleRowAndThreeAcrossGrid() {
        show(SeriesListViewState(series = manySeries(), isLoading = false, hasConnectedServer = true))
        val title = bounds("Series")
        val count = bounds("24 series")
        val search = bounds("Search series")
        // One title row (no top bar above a separate search row): all three share a line.
        listOf(count, search).forEach { assert(it.top < title.bottom && it.bottom > title.top) { "not in the title row: $it vs $title" } }
        assert(title.top >= 24.dp) { "title at ${title.top}, expected the page's 24 top padding" }
        val (a, b, c, d) = (1..4).map { bounds("Series $it") }
        assert(a.top == b.top && b.top == c.top) { "first row not 3 across: $a $b $c" }
        assert(a.left < b.left && b.left < c.left) { "first row order: $a $b $c" }
        assert(d.top > a.top && d.left == a.left) { "4th card should start the second row: $d vs $a" }
    }

    @Test
    fun wideWebNoServerHasNoSearchAndAnOwnSizeConnectButton() {
        show(SeriesListViewState(series = emptyList(), isLoading = false, hasConnectedServer = false))
        compose.onNodeWithText("Search series").assertDoesNotExist()
        val button = bounds("Connect a server")
        // The text's own width plus padding: far under the 1200 column (today's button is 720 wide).
        assert(button.right - button.left < 300.dp) { "Connect a server is ${button.right - button.left} wide" }
    }

    @Test
    fun notForcedKeepsTopBarAndSearchFieldAtDesktopSize() {
        show(SeriesListViewState(series = manySeries(), isLoading = false, hasConnectedServer = true), web = false)
        val title = bounds("Series")
        val search = bounds("Search series")
        assert(search.top >= title.bottom) { "search field should sit under the top bar: $search vs $title" }
        compose.onNodeWithText("24 series").assertDoesNotExist()
    }

    private fun search() = compose.onNodeWithText("Search series")

    @Test
    fun countIsALiveRegionOnlyWhileSearchingAndAnnouncedAfterTypingPauses() {
        show(SeriesListViewState(series = manySeries(), isLoading = false, hasConnectedServer = true))
        compose.onNodeWithText("24 series").assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.LiveRegion))
        compose.mainClock.autoAdvance = false
        search().performTextInput("Series 1")
        compose.mainClock.advanceTimeBy(100)
        // The visible count follows at once; nothing is a live region (so nothing stale is read) until typing pauses.
        compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion)).assertDoesNotExist()
        compose.onNodeWithText("11 of 24 series", useUnmergedTree = true).assertExists()
        compose.mainClock.advanceTimeBy(600)
        compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion)).assert(
            SemanticsMatcher("announces the settled count") { it.config.getOrNull(SemanticsProperties.ContentDescription)?.single() == "11 of 24 series" })
    }

    @Test
    fun seriesPageLoadErrorWithNoBooksShowsTheErrorBoxAlone() {
        compose.setContent {
            ParrotTheme { CompositionLocalProvider(LocalWindowWidthClass provides WindowWidthClass.Expanded, LocalWebSite provides true) {
                SeriesDetailScreenContent(SeriesDetailViewState(seriesName = "Dune", isLoading = false, error = AppError.UnknownError(RuntimeException("x"))), IntentDispatcher {})
            } }
        }
        compose.onAllNodesWithText("Try again").assertCountEquals(1)
        compose.onNodeWithText("No books in this series").assertDoesNotExist()
    }

    @Test
    fun clearButtonHandsFocusToTheSearchField() {
        show(SeriesListViewState(series = manySeries(), isLoading = false, hasConnectedServer = true))
        search().performTextInput("Series 1")
        compose.onNodeWithContentDescription("Clear search").requestFocus()
        compose.onNodeWithContentDescription("Clear search").performKeyInput { pressKey(Key.Enter) }
        compose.waitForIdle()
        compose.onNodeWithText("Search series").assertIsFocused()
    }

    @Test
    fun escClearsTheTextThenASecondEscLeavesTheField() {
        show(SeriesListViewState(series = manySeries(), isLoading = false, hasConnectedServer = true))
        search().performTextInput("Series 1")
        compose.onNode(hasSetTextAction()).performKeyInput { pressKey(Key.Escape) }
        compose.waitForIdle()
        compose.onNodeWithText("Search series").assertIsFocused()
        compose.onNodeWithContentDescription("Clear search").assertDoesNotExist()
        compose.onNode(hasSetTextAction()).performKeyInput { pressKey(Key.Escape) }
        compose.waitForIdle()
        compose.onNode(hasSetTextAction()).assertIsNotFocused()
    }

    @Test
    fun theTitleRowAndTheCardsAreInTheGridAndTheFieldIsInTheTitleRow() {
        show(SeriesListViewState(series = manySeries(), isLoading = false, hasConnectedServer = true))
        compose.onNode(hasContentDescription("Series") and hasAnyDescendant(hasText("Series")) and hasAnyDescendant(hasText("Series 1"))).assertExists()
        compose.onNode(hasSetTextAction() and hasAnyAncestor(hasContentDescription("Series"))).assertExists()
    }

    @Test
    fun backToSeriesReadsOnlyThatAndStaysAButton() {
        compose.setContent {
            ParrotTheme { CompositionLocalProvider(LocalWindowWidthClass provides WindowWidthClass.Expanded, LocalWebSite provides true) {
                SeriesDetailScreenContent(SeriesDetailViewState(seriesName = "Dune", isLoading = false), IntentDispatcher {})
            } }
        }
        compose.onNode(hasContentDescription("Back to Series")).assert(
            SemanticsMatcher("reads only Back to Series, as a button") {
                it.config.getOrNull(SemanticsProperties.Text) == null && it.config.getOrNull(SemanticsProperties.Role) == Role.Button &&
                    it.config.getOrNull(SemanticsActions.OnClick) != null
            })
    }

    @Test
    fun noServerConnectButtonSits16BelowTheMessage() {
        show(SeriesListViewState(series = emptyList(), isLoading = false, hasConnectedServer = false))
        val message = bounds(SeriesStringsTest.EMPTY_MESSAGE)
        // The text's own box ends at the message; the button's box starts a spec 16 lower (its text sits inside it).
        assertEquals(16f, compose.onNode(hasClickAction() and hasText("Connect a server")).getUnclippedBoundsInRoot().top.value - message.bottom.value, 0.5f)
    }

    @Test
    fun compactSeriesOffersToContinueTheStartedBook() {
        val state = SeriesWebScreenshotTest.seriesPage
        val started = state.rows.single { it.state == BookReadingState.Started }
        val actions = mutableListOf<SeriesDetailIntent>()
        showCompactDetail(state, actions)
        compose.onNodeWithText("Continue reading").performClick()
        assertEquals(listOf(SeriesDetailIntent.OnContinueClicked(started.book)), actions)
    }

    @Test
    fun compactSeriesSingleUnreadBookHasASimpleCountAndLargerCover() {
        val initial = SeriesWebScreenshotTest.seriesPage
        val unread = initial.rows.first { it.state == BookReadingState.NotStarted }
        showCompactDetail(initial.copy(rows = listOf(unread), finishedCount = 0, inProgressCount = 0), mutableListOf())
        compose.onNodeWithText("1 book").assertIsDisplayed()
        compose.onNodeWithText("Continue reading").assertDoesNotExist()
        compose.onNode(hasContentDescription(unread.book.title, substring = true))
            .assertHeightIsAtLeast(100.dp)
    }

    private fun showCompactDetail(state: SeriesDetailViewState, actions: MutableList<SeriesDetailIntent>) = compose.setContent {
        ParrotTheme {
            CompositionLocalProvider(LocalWindowWidthClass provides WindowWidthClass.Compact) {
                SeriesDetailScreenContent(state, IntentDispatcher { actions += it })
            }
        }
    }

    companion object {
        fun manySeries() = (1..24).map {
            SeriesListUiModel(uuid = "s$it", name = "Series $it", featured = null, coverUrl = null,
                bookCount = 3, finishedCount = if (it % 3 == 0) 1 else 0, author = "Author $it", progress = if (it % 2 == 0) 0.4 else 0.0)
        }
    }
}

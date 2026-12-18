package com.retro99.books.ui.series

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.retro99.analytics.api.Analytics
import com.retro99.analytics.testing.RecordingAnalytics
import com.retro99.base.ui.IntentDispatcher
import com.retro99.base.ui.compose.LocalWindowWidthClass
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.base.ui.compose.WindowWidthClass
import com.retro99.books.domain.BookReadingState
import com.retro99.books.ui.BooksScreenshotTest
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

/** Browse's empty state, counted labels and search field names, narrow and wide web. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1280dp-h800dp-land-mdpi")
class SeriesStringsTest {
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

    private fun show(wideWeb: Boolean, content: @Composable () -> Unit) = compose.setContent {
        ParrotTheme {
            CompositionLocalProvider(
                LocalWindowWidthClass provides if (wideWeb) WindowWidthClass.Expanded else WindowWidthClass.Compact,
                LocalWebSite provides wideWeb,
                content = content,
            )
        }
    }

    private val empty = SeriesListViewState(series = emptyList(), isLoading = false, hasConnectedServer = false)

    private fun emptyStateSaysBooksCanHaveSeriesAndOpensTheLibrary(wideWeb: Boolean) {
        var opened = 0
        show(wideWeb) { SeriesListScreenContent(empty, IntentDispatcher {}, onConnectServer = {}, onOpenLibrary = { opened++ }) }
        compose.onNodeWithText(EMPTY_MESSAGE).assertIsDisplayed()
        compose.onNodeWithText("in this browser", substring = true).assertDoesNotExist()
        compose.onNodeWithText("from this phone", substring = true).assertDoesNotExist()
        compose.onNode(hasClickAction() and hasText("Connect a server")).assertExists()
        compose.onNode(hasClickAction() and hasText("Go to your books")).performClick()
        assertEquals(1, opened)
    }

    @Test
    fun narrowEmptyStateSaysBooksCanHaveSeriesAndOpensTheLibrary() = emptyStateSaysBooksCanHaveSeriesAndOpensTheLibrary(wideWeb = false)

    @Test
    fun wideEmptyStateSaysBooksCanHaveSeriesAndOpensTheLibrary() = emptyStateSaysBooksCanHaveSeriesAndOpensTheLibrary(wideWeb = true)

    @Test
    fun noLibraryActionWhenNoneIsGiven() {
        show(wideWeb = false) { SeriesListScreenContent(empty, IntentDispatcher {}) }
        compose.onNodeWithText(EMPTY_MESSAGE).assertIsDisplayed()
        compose.onNodeWithText("Go to your books").assertDoesNotExist()
    }

    @Test
    fun oneBookIsSingularOnTheCardAndTheSeriesPage() {
        val one = SeriesListUiModel(uuid = "c", name = "Colours", featured = null, coverUrl = null, bookCount = 1)
        show(wideWeb = false) { SeriesListScreenContent(SeriesListViewState(series = listOf(one), isLoading = false, hasConnectedServer = true), IntentDispatcher {}) }
        compose.onNodeWithText("1 book · not started").assertExists()
    }

    @Test
    fun seriesPageCountsAreSingularForOne() {
        val row = SeriesDetailRow("b1", BooksScreenshotTest.book.copy(uuid = "b1", title = "Red Book"), 1.0, null)
        show(wideWeb = false) {
            SeriesDetailScreenContent(SeriesDetailViewState(seriesName = "Colours", isLoading = false, rows = listOf(row)), IntentDispatcher {})
        }
        compose.onNodeWithText("1 book").assertExists()
    }

    @Test
    fun seriesRowsShowTheSharedRulesStates() {
        fun row(id: String, progress: Double?, state: BookReadingState) =
            SeriesDetailRow(id, BooksScreenshotTest.book.copy(uuid = id, title = "Book $id"), null, progress, state)
        val rows = listOf(
            row("opened", 0.0, BookReadingState.Started),
            row("read", 0.985, BookReadingState.Finished),
            row("marked", 0.1, BookReadingState.Finished),
            row("never", null, BookReadingState.NotStarted),
        )
        show(wideWeb = false) {
            SeriesDetailScreenContent(SeriesDetailViewState(seriesName = "Colours", isLoading = false, rows = rows), IntentDispatcher {})
        }
        compose.onNodeWithText("Started").assertExists()
        compose.onAllNodesWithText("✓ Finished").assertCountEquals(2)
        compose.onNodeWithText("Not started").assertExists()
        compose.onNodeWithText("10%").assertDoesNotExist()
    }

    @Test
    fun aSeriesWithAnOpenedBookAtZeroIsInProgress() {
        val one = SeriesListUiModel(uuid = "c", name = "Colours", featured = null, coverUrl = null, bookCount = 1, startedCount = 1)
        show(wideWeb = false) { SeriesListScreenContent(SeriesListViewState(series = listOf(one), isLoading = false, hasConnectedServer = true), IntentDispatcher {}) }
        compose.onNodeWithText("1 book · in progress").assertExists()
    }

    @Test
    fun countLabelUsesPlurals() {
        show(wideWeb = true) {
            SeriesListScreenContent(SeriesListViewState(series = SeriesWebLayoutTest.manySeries().take(1), isLoading = false, hasConnectedServer = true), IntentDispatcher {})
        }
        compose.onNodeWithText("1 series").assertExists()
    }

    @Test
    fun countLabelSaysHowManyMatchOfTheTotal() {
        show(wideWeb = true) {
            SeriesListScreenContent(SeriesListViewState(series = SeriesWebLayoutTest.manySeries(), isLoading = false, hasConnectedServer = true), IntentDispatcher {})
        }
        compose.onNodeWithText("24 series").assertExists()
        // "Series 2" and "Series 20" to "Series 24".
        compose.onNode(hasSetTextAction() and hasContentDescription("Search series")).performTextInput("Series 2")
        compose.onNodeWithText("6 of 24 series").assertExists()
    }

    @Test
    fun browseSearchFieldHasAName() {
        show(wideWeb = true) { SeriesListScreenContent(SeriesListViewState(series = SeriesWebLayoutTest.manySeries(), isLoading = false, hasConnectedServer = true), IntentDispatcher {}) }
        compose.onNode(hasSetTextAction() and hasContentDescription("Search series")).assertExists()
    }

    @Test
    fun seriesPageSearchFieldHasAName() {
        show(wideWeb = false) {
            SeriesDetailScreenContent(SeriesDetailViewState(seriesName = "Colours", isLoading = false, isSearchVisible = true), IntentDispatcher {})
        }
        compose.onNode(hasSetTextAction() and hasContentDescription("Search title or author")).assertExists()
    }

    private fun unknownSeriesSaysNotFoundAndLinksBack(wideWeb: Boolean) {
        var back = 0
        show(wideWeb) {
            SeriesDetailScreenContent(SeriesDetailViewState(seriesName = "Nope", isLoading = false, notFound = true), IntentDispatcher {
                if (it == com.retro99.books.ui.series.detail.SeriesDetailIntent.OnOpenSeriesList) back++
            })
        }
        compose.onNodeWithText("Series not found").assertIsDisplayed()
        compose.onNodeWithText("No books in this series").assertDoesNotExist()
        compose.onAllNodes(hasClickAction() and hasText("Back to Series")).onFirst().performClick()
        assertEquals(1, back)
    }

    @Test
    fun unknownSeriesSaysNotFoundAndLinksBackNarrow() = unknownSeriesSaysNotFoundAndLinksBack(wideWeb = false)

    @Test
    fun unknownSeriesSaysNotFoundAndLinksBackWideWeb() = unknownSeriesSaysNotFoundAndLinksBack(wideWeb = true)

    companion object {
        const val EMPTY_MESSAGE =
            "Series come from a book’s details or from a Storyteller or Audiobookshelf server. To start one, open a book, choose Edit details and fill in Series."
    }
}

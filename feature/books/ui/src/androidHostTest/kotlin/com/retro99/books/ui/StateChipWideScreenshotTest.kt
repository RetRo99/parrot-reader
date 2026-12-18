package com.retro99.books.ui

import androidx.compose.foundation.text.input.TextFieldState
import com.retro99.analytics.api.Analytics
import com.retro99.analytics.testing.RecordingAnalytics
import com.retro99.base.ui.IntentDispatcher
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.testing.Shot
import com.retro99.base.ui.testing.captureWindow
import com.retro99.books.domain.BookReadingState
import com.retro99.books.ui.components.LibraryViewChips
import com.retro99.books.ui.list.BooksListScreenContent
import com.retro99.books.ui.list.BooksListViewState
import com.retro99.books.ui.model.BookListViewMode
import com.retro99.books.ui.series.SeriesListScreenContent
import com.retro99.books.ui.series.SeriesListViewState
import com.retro99.books.ui.series.model.SeriesListUiModel
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Round 3 (owner decisions 1): the Library's reading-state filter shows as a clearable chip at Medium and up too, in the
 * Library and in the Series view. Tablet and desktop only: the phone's upright pictures stay as they are.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class StateChipWideScreenshotTest {
    @Before
    fun provideAnalytics() {
        startKoin { modules(module { single<Analytics> { RecordingAnalytics() } }) }
    }

    @After
    fun closeKoin() = stopKoin()

    private fun wide(screen: String, content: @androidx.compose.runtime.Composable () -> Unit) {
        for (size in listOf(Shot.TabletNight, Shot.DesktopNight)) {
            captureWindow(screen, size.width, size.qualifiers, EmberMode.Night, content = content)
        }
    }

    @Test
    fun libraryStateChip() = wide("LibraryStateChip") {
        BooksListScreenContent(
            viewState = BooksListViewState(
                books = listOf(BooksScreenshotTest.book),
                viewMode = BookListViewMode.LIST,
                isLoading = false,
                isCompact = false,
                stateFilter = BookReadingState.NotStarted,
            ),
            searchFieldState = TextFieldState(),
            intentDispatcher = IntentDispatcher {},
        )
    }

    @Test
    fun seriesStateChip() = wide("SeriesStateChip") {
        SeriesListScreenContent(
            viewState = SeriesListViewState(
                series = listOf(
                    SeriesListUiModel(uuid = "lotr", name = "The Lord of the Rings", featured = null, coverUrl = null,
                        bookCount = 3, finishedCount = 1, author = "J. R. R. Tolkien", progress = 0.4),
                    SeriesListUiModel(uuid = "discworld", name = "Discworld", featured = null, coverUrl = null,
                        bookCount = 41, author = "Terry Pratchett"),
                ),
                isLoading = false,
                hasConnectedServer = true,
            ),
            intentDispatcher = IntentDispatcher {},
            libraryViews = { padding -> LibraryViewChips(seriesSelected = true, onBooks = {}, onSeries = {}, horizontalPadding = padding) },
            stateFilter = BookReadingState.Started,
        )
    }
}

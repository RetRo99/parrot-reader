package com.retro99.books.ui

import androidx.compose.foundation.text.input.TextFieldState
import com.retro99.analytics.api.Analytics
import com.retro99.analytics.testing.RecordingAnalytics
import com.retro99.base.ui.IntentDispatcher
import com.retro99.base.ui.testing.Shot
import com.retro99.books.ui.list.BooksListScreenContent
import com.retro99.books.ui.list.BooksListViewState
import com.retro99.books.ui.list.LibraryView
import com.retro99.books.domain.UserShelf
import com.retro99.books.ui.model.BookFilterState
import com.retro99.books.ui.model.BookListViewMode
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Library with search open and the query "Pride" (grid mode: its header is the wider one). */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class LibrarySearchScreenshotTest(private val shot: Shot) {
    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun shots() = listOf(Shot.PhoneNight, Shot.DesktopNight).map { arrayOf<Any>(it) }
    }

    @Before
    fun provideAnalytics() {
        startKoin { modules(module { single<Analytics> { RecordingAnalytics() } }) }
    }

    @After
    fun closeKoin() = stopKoin()

    @Test
    fun librarySearch() = shot.capture("LibrarySearch") {
        BooksListScreenContent(
            viewState = BooksListViewState(
                books = listOf(BooksScreenshotTest.book),
                viewMode = BookListViewMode.GRID,
                isLoading = false,
                isCompact = shot == Shot.PhoneNight,
                compactLibrary = shot == Shot.PhoneNight,
                libraryView = LibraryView.Shelves.takeIf { shot == Shot.PhoneNight },
                shelves = if (shot == Shot.PhoneNight) listOf(UserShelf("s1", "Classics", listOf(BooksScreenshotTest.book.uuid))) else emptyList(),
                filterState = BookFilterState(shelfId = "s1".takeIf { shot == Shot.PhoneNight }),
                isSearchActive = true,
                searchQuery = "Pride",
            ),
            searchFieldState = TextFieldState("Pride"),
            intentDispatcher = IntentDispatcher {},
        )
    }
}

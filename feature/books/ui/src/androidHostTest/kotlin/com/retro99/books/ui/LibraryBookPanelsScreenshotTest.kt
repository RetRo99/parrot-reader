package com.retro99.books.ui

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import com.retro99.analytics.api.Analytics
import com.retro99.analytics.testing.RecordingAnalytics
import com.retro99.base.ui.IntentDispatcher
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ListDetailPanes
import com.retro99.base.ui.testing.captureWindow
import com.retro99.books.ui.list.BooksListScreenContent
import com.retro99.books.ui.list.BooksListViewState
import com.retro99.books.ui.model.BookListViewMode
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

/** A10: the Library list beside Book details, at the sizes that have two panes (840 dp and up), Night; the open book is the selected row. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class LibraryBookPanelsScreenshotTest {
    // CoilImage asks Koin for Analytics.
    @Before
    fun provideAnalytics() {
        startKoin { modules(module { single<Analytics> { RecordingAnalytics() } }) }
    }

    @After
    fun closeKoin() = stopKoin()

    @Test
    fun tabletSideways() = panels("tabletLand", "w1280dp-h800dp-land-xhdpi")

    @Test
    fun bigPhoneSideways() = panels("phoneLandBig", "w891dp-h411dp-land-xxhdpi")

    @Test
    fun desktop() = panels("desktopPanels", "w1440dp-h900dp-land-mdpi")

    private fun panels(width: String, qualifiers: String) =
        captureWindow("LibraryBookPanels", width, qualifiers, EmberMode.Night, page = false) {
            ListDetailPanes(
                list = { Library() },
                page = { bookDetailContent() },
                selection = BooksScreenshotTest.book.uuid,
            )
        }

    @Composable
    private fun Library() = BooksListScreenContent(
        viewState = BooksListViewState(books = listOf(BooksScreenshotTest.book), viewMode = BookListViewMode.LIST, isLoading = false),
        searchFieldState = TextFieldState(),
        intentDispatcher = IntentDispatcher {},
    )
}

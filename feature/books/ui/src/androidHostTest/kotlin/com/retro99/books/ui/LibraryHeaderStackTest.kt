package com.retro99.books.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import com.retro99.books.ui.components.LibraryViewChips
import com.retro99.books.ui.model.BookListViewMode
import com.retro99.books.ui.model.BookFilterState
import com.retro99.books.ui.model.BookQuickFilter
import com.retro99.books.ui.model.BookSortConfig
import com.retro99.books.ui.model.BookSortOption
import com.retro99.books.ui.model.SortDirection
import androidx.compose.ui.test.onNodeWithText
import com.retro99.analytics.api.Analytics
import com.retro99.analytics.testing.RecordingAnalytics
import com.retro99.base.ui.IntentDispatcher
import com.retro99.base.ui.compose.LocalWindowWidthClass
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.base.ui.compose.WindowWidthClass
import com.retro99.books.ui.list.BooksListScreenContent
import com.retro99.books.ui.list.BooksListViewState
import kotlin.test.assertTrue
import org.junit.After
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

/**
 * QA-BUG-2276, 2378, 2391: in a wide window (a phone sideways, a desktop browser) the blocks the host puts
 * above the list stand one under the other. They were drawn in one Box, so the Continue card covered the chips.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w891dp-h411dp-land-mdpi")
class LibraryHeaderStackTest {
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

    @Test
    fun blocksAboveTheListNeverOverlapInAWideWindow() {
        val books = List(3) { BooksScreenshotTest.book.copy(uuid = "book-$it", title = "Book $it") }
        compose.setContent {
            ParrotTheme {
                CompositionLocalProvider(LocalWindowWidthClass provides WindowWidthClass.Medium) {
                    BooksListScreenContent(
                        viewState = BooksListViewState(books = books, isLoading = false),
                        searchFieldState = TextFieldState(),
                        intentDispatcher = IntentDispatcher {},
                        headerContent = { _, _ ->
                            Text("Header block one")
                            Text("Header block two")
                        },
                    )
                }
            }
        }
        val one = compose.onNodeWithText("Header block one").getUnclippedBoundsInRoot()
        val two = compose.onNodeWithText("Header block two").getUnclippedBoundsInRoot()
        assertTrue(two.top >= one.bottom, "second block starts at ${two.top}, first ends at ${one.bottom}")
    }
    @Test
    @Config(qualifiers = "w870dp-h320dp-land-mdpi")
    fun theFoldCoverShowsTheFirstBookUnderItsHeaderWhenSideways() = checkFoldLandscapeFirstBook(1f)

    @Test
    @Config(qualifiers = "w870dp-h320dp-land-mdpi")
    fun theFoldCoverShowsTheFirstBookAtEnlargedTextWhenSideways() = checkFoldLandscapeFirstBook(1.3f)

    private fun checkFoldLandscapeFirstBook(fontScale: Float) {
        val book = BooksScreenshotTest.book.copy(title = "First book on the shelf")
        compose.setContent {
            ParrotTheme {
                val density = LocalDensity.current
                CompositionLocalProvider(
                    LocalWindowWidthClass provides WindowWidthClass.Medium,
                    LocalDensity provides Density(density.density, fontScale),
                ) {
                    BooksListScreenContent(
                        viewState = BooksListViewState(books = listOf(book), viewMode = BookListViewMode.LIST, isLoading = false),
                        searchFieldState = TextFieldState(),
                        intentDispatcher = IntentDispatcher {},
                        headerContent = { _, _ -> LibraryViewChips(seriesSelected = false, onBooks = {}, onSeries = {}) },
                    )
                }
            }
        }
        compose.onAllNodesWithText("Catalogues").assertCountEquals(0)
        compose.onAllNodesWithContentDescription("Catalogues").assertCountEquals(0)
        val bookTop = compose.onNodeWithText(book.title).getUnclippedBoundsInRoot().top
        val screenBottom = compose.onRoot().getUnclippedBoundsInRoot().bottom
        val room = screenBottom - bookTop
        // At enlarged text the cover has room for the title line before scrolling to the metadata.
        val minimumRoom = if (fontScale == 1f) 48.dp else 32.dp
        assertTrue(room >= minimumRoom, "The opening Fold Library only leaves $room for the first book")
    }
    @Test
    @Config(qualifiers = "fr-w600dp-h320dp-land-mdpi")
    fun aNarrowSidewaysLibraryKeepsBothDisplayButtonsWithLongSortCopy() = checkDisplayButtonsWithLongSortCopy()

    @Test
    @Config(qualifiers = "fr-w1440dp-h320dp-land-mdpi")
    fun aWideSidewaysLibraryKeepsBothDisplayButtonsWithLargeText() = checkDisplayButtonsWithLongSortCopy()

    private fun checkDisplayButtonsWithLongSortCopy() {
        val book = BooksScreenshotTest.book
        compose.setContent {
            ParrotTheme {
                val density = LocalDensity.current
                CompositionLocalProvider(
                    LocalWindowWidthClass provides WindowWidthClass.Medium,
                    LocalDensity provides Density(density.density, fontScale = 1.8f),
                ) {
                    Box(Modifier.fillMaxSize().padding(start = 80.dp)) {
                        BooksListScreenContent(
                            viewState = BooksListViewState(
                                books = listOf(book),
                                filterState = BookFilterState(activeQuickFilters = setOf(BookQuickFilter.FAVORITES)),
                                favoriteBookUuids = setOf(book.uuid),
                                sortConfig = BookSortConfig(BookSortOption.DATE_PUBLISHED, SortDirection.DESCENDING),
                                viewMode = BookListViewMode.LIST,
                                isLoading = false,
                            ),
                            searchFieldState = TextFieldState(),
                            intentDispatcher = IntentDispatcher {},
                        )
                    }
                }
            }
        }
        val screen = compose.onRoot().getUnclippedBoundsInRoot()
        for (label in listOf("Liste", "Grille")) {
            val bounds = compose.onNodeWithContentDescription(label).getUnclippedBoundsInRoot()
            assertTrue(
                bounds.right - bounds.left >= 38.dp && bounds.right <= screen.right,
                "$label has a clipped target: $bounds inside $screen",
            )
        }
        val display = compose.onNodeWithContentDescription("Grille").getUnclippedBoundsInRoot()
        val filter = compose.onNodeWithContentDescription("Filtres, 1 actifs").getUnclippedBoundsInRoot()
        assertTrue(filter.top >= display.bottom, "Narrow landscape needs separate rows for long toolbar labels")
    }
}

package com.retro99.books.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.retro99.analytics.api.Analytics
import com.retro99.analytics.testing.RecordingAnalytics
import com.retro99.base.ui.IntentDispatcher
import com.retro99.base.ui.compose.LocalWindowWidthClass
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.base.ui.compose.WindowWidthClass
import com.retro99.books.ui.list.BooksListIntent
import com.retro99.books.ui.list.BooksListScreenContent
import com.retro99.books.ui.list.BooksListViewState
import com.retro99.books.ui.model.BookListViewMode
import com.retro99.books.ui.model.BookQuickFilter
import com.retro99.books.ui.model.BookSortOption
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w390dp-h844dp-port-xxhdpi")
class LibraryA5Test {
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


    private val defaultState = BooksListViewState(books = listOf(BooksScreenshotTest.book), favoriteBookUuids = setOf(BooksScreenshotTest.book.uuid), viewMode = BookListViewMode.LIST, isLoading = false, isCompact = true)

    private fun showLibrary(start: BooksListViewState = defaultState) {
        compose.setContent {
            var state by androidx.compose.runtime.remember { mutableStateOf(start) }
            val search = androidx.compose.runtime.remember { TextFieldState(start.searchQuery) }
            ParrotTheme {
                CompositionLocalProvider(LocalWindowWidthClass provides WindowWidthClass.Compact) {
                    BooksListScreenContent(
                        viewState = state,
                        searchFieldState = search,
                        onNavigateToAddBooks = { addBooksOpened++ },
                        intentDispatcher = IntentDispatcher {
                            intents += it
                            state = when (it) {
                                is BooksListIntent.OnLibraryOptionsApplied -> state.copy(sortConfig = it.sort, filterState = it.filter)
                                else -> state
                            }
                        },
                    )
                }
            }
        }
    }
    private val intents = mutableListOf<BooksListIntent>()
    private var addBooksOpened = 0

    private fun openBrowse() = compose.onNodeWithContentDescription("Browse library,", substring = true).performClick()

    @Test fun `Browse offers the four named views`() {
        showLibrary()
        openBrowse()
        listOf("Shelves", "Series", "Authors", "All books").forEach {
            compose.onNode(hasText(it) and !hasContentDescription("Browse library,", substring = true)).assertIsDisplayed()
        }
    }

    @Test fun `search sits above Library content`() {
        showLibrary(defaultState.copy(isSearchActive = true, searchQuery = "Pride"))
        val search = compose.onNode(hasSetTextAction()).getUnclippedBoundsInRoot()
        val book = compose.onNodeWithText(BooksScreenshotTest.book.title).getUnclippedBoundsInRoot()
        assertTrue("Search must be above the first book", search.bottom <= book.top)
    }

    @Test fun `Library has one icon only plus opening the Add books page`() {
        showLibrary()
        compose.onAllNodesWithContentDescription("Add books").assertCountEquals(1)
        compose.onAllNodesWithText("Add").assertCountEquals(0)
        compose.onNodeWithContentDescription("Add books").performClick()
        assertEquals(1, addBooksOpened)
        compose.onAllNodesWithText("From this device").assertCountEquals(0)
    }

    @Test fun `one sheet keeps sort and filters together`() {
        showLibrary()
        compose.onNodeWithContentDescription("Sort & filter", substring = true).performClick()
        compose.onNodeWithText("Author").performClick()
        compose.onNodeWithText("More filters").performScrollTo().performClick()
        compose.onNodeWithText("Favorites").performScrollTo().performClick()
        compose.onNodeWithText("Author").performScrollTo().assertIsSelected()
        assertTrue(intents.none { it is BooksListIntent.OnLibraryOptionsApplied })
        compose.onNodeWithText("Apply ·", substring = true).performClick()
        val applied = intents.filterIsInstance<BooksListIntent.OnLibraryOptionsApplied>().single()
        assertEquals(BookSortOption.AUTHOR, applied.sort.option)
        assertEquals(setOf(BookQuickFilter.FAVORITES), applied.filter.activeQuickFilters)
    }

    @Test fun `choosing Shelves and returning to All books preserves the list preference`() {
        showLibrary(defaultState.copy(stateFilter = com.retro99.books.domain.BookReadingState.Finished))
        openBrowse()
        compose.onNodeWithText("Shelves").performClick()
        compose.onNodeWithContentDescription("Browse library, Shelves").assertIsDisplayed()
        openBrowse()
        compose.onNodeWithText("All books").performClick()
        compose.onNodeWithContentDescription("Browse library, All books").assertIsDisplayed()
        assertTrue(intents.none {
            it is BooksListIntent.OnViewModeChanged || it is BooksListIntent.OnShelfFilterSelected ||
                it is BooksListIntent.OnStateFilterSelected
        })
    }

    @Test fun `a stored Shelves view opens with Shelves selected in Browse`() {
        showLibrary(defaultState.copy(viewMode = BookListViewMode.SHELVES))
        openBrowse()
        compose.onNode(hasText("Shelves") and !hasContentDescription("Browse library,", substring = true)).assertIsSelected()
    }

    @Test fun `Authors waits for loading before saying there are no authors`() {
        showLibrary(defaultState.copy(books = emptyList(), isLoading = true))
        openBrowse()
        compose.onNodeWithText("Authors").performClick()
        compose.onAllNodesWithText("No authors in this library yet.").assertCountEquals(0)
    }

}

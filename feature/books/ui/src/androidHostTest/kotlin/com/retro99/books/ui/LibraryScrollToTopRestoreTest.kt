package com.retro99.books.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToIndex
import com.retro99.analytics.api.Analytics
import com.retro99.analytics.testing.RecordingAnalytics
import com.retro99.base.ui.IntentDispatcher
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.books.domain.UserShelf
import com.retro99.books.ui.list.BooksListScreenContent
import com.retro99.books.ui.list.BooksListViewState
import com.retro99.books.ui.list.applyingSettings
import com.retro99.books.ui.model.BookFilterState
import com.retro99.books.ui.model.BookListSettings
import com.retro99.books.ui.model.BookListViewMode
import com.retro99.books.ui.model.openingTag
import com.retro99.books.ui.model.withShelf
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
 * After the app's process was restored the Library keeps its place, and a second tap on the Books
 * tab still scrolls it up: the tab's request count starts over at 0 then, and the Library's own
 * count is not saved either, so the two agree. Grid view: the list's sort effect scrolls only the
 * list on a first composition, so only the grid shows a stray scroll to top.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LibraryScrollToTopRestoreTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1)
    val rule = createAndroidComposeRule<ComponentActivity>()

    @Before
    fun provideAnalytics() {
        startKoin { modules(module { single<Analytics> { RecordingAnalytics() } }) }
    }

    @After
    fun closeKoin() = stopKoin()

    @Test
    fun `after a restored process a tab reselect still scrolls the library up`() {
        val books = (0 until 60).map { index ->
            val number = index.toString().padStart(2, '0')
            BooksScreenshotTest.book.copy(uuid = "book-$number", title = "Book $number")
        }
        // Before the process died the tab had asked once; the restored holder counts from 0 again.
        var requestBeforeRestore = 1
        val reselected = mutableStateOf(false)
        val restoration = StateRestorationTester(rule)
        restoration.setContent {
            ParrotTheme(EmberMode.Night) {
                BooksListScreenContent(
                    viewState = BooksListViewState(books = books, isLoading = false, viewMode = BookListViewMode.GRID),
                    searchFieldState = TextFieldState(),
                    intentDispatcher = IntentDispatcher {},
                    scrollToTopRequest = if (reselected.value) 1 else requestBeforeRestore,
                )
            }
        }
        rule.onAllNodes(hasScrollToIndexAction()).onFirst().performScrollToIndex(50)
        rule.onNodeWithText("Book 00").assertDoesNotExist()

        requestBeforeRestore = 0
        restoration.emulateSavedInstanceStateRestore()

        // A saved count (1) against the restored tab's 0 would read as a new request and scroll up.
        rule.onNodeWithText("Book 00").assertDoesNotExist()

        reselected.value = true
        rule.waitForIdle()

        rule.onNodeWithText("Book 00").assertExists()
    }

    private val deepBooks = (0 until 60).map { index ->
        val number = index.toString().padStart(2, '0')
        BooksScreenshotTest.book.copy(uuid = "book-$number", title = "Book $number")
    }

    /** Leaves the Library deep in the list, changes [change] while it is gone, and comes back: as a book page does. */
    private fun returnFromBookPage(mode: BookListViewMode, chipRow: Boolean = false, change: (BooksListViewState) -> BooksListViewState) {
        var state = BooksListViewState(
            books = deepBooks,
            isLoading = false,
            viewMode = mode,
            isCompact = true,
            bookTags = deepBooks.associate { it.uuid to listOf("cosy") },
            shelves = if (chipRow) listOf(UserShelf(id = "s1", name = "Keep", bookUuids = deepBooks.map { it.uuid })) else emptyList(),
        )
        val restoration = StateRestorationTester(rule)
        restoration.setContent {
            ParrotTheme(EmberMode.Night) {
                BooksListScreenContent(viewState = state, searchFieldState = TextFieldState(), intentDispatcher = IntentDispatcher {})
            }
        }
        rule.waitForIdle()
        rule.onAllNodes(hasScrollToIndexAction()).onFirst().performScrollToIndex(50)
        rule.onNodeWithText("Book 00").assertDoesNotExist()
        state = change(state)
        restoration.emulateSavedInstanceStateRestore()
        rule.waitForIdle()
    }

    private val tagged: (BooksListViewState) -> BooksListViewState = { it.applyingSettings(BookListSettings(filterState = BookFilterState(tag = "cosy"), viewMode = it.viewMode).openingTag("cosy")) }
    private val shelved: (BooksListViewState) -> BooksListViewState = { it.applyingSettings(BookListSettings(viewMode = it.viewMode).withShelf("s1")) }

    @Test
    fun `a tag set on a book page opens the grid at the first book on return`() {
        returnFromBookPage(BookListViewMode.GRID, change = tagged)
        rule.onNodeWithText("Book 00").assertExists()
    }

    @Test
    fun `a tag set on a book page opens the list at the first book on return`() {
        returnFromBookPage(BookListViewMode.LIST, change = tagged)
        rule.onNodeWithText("Book 00").assertExists()
    }

    @Test
    fun `a shelf opened on a book page opens at the first book on return`() {
        returnFromBookPage(BookListViewMode.GRID, change = shelved)
        rule.onNodeWithText("Book 00").assertExists()
    }

    @Test
    fun `back from a book with nothing changed keeps the place`() {
        returnFromBookPage(BookListViewMode.GRID) { it }
        rule.onNodeWithText("Book 00").assertDoesNotExist()
    }

    // The selected chip asked to be brought into view on every return, and the pinned row passed that on to the grid.
    @Test
    fun `back from a book with nothing changed keeps the place under the chip row`() {
        returnFromBookPage(BookListViewMode.GRID, chipRow = true) { it }
        rule.onNodeWithText("Book 00").assertDoesNotExist()
    }

    @Test
    fun `a shelf opened on a book page opens at the first book under the chip row`() {
        returnFromBookPage(BookListViewMode.GRID, chipRow = true, change = shelved)
        rule.onNodeWithText("Book 00").assertExists()
    }
}

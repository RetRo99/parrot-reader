package com.retro99.books.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.retro99.analytics.api.Analytics
import com.retro99.analytics.testing.RecordingAnalytics
import com.retro99.base.ui.IntentDispatcher
import com.retro99.base.ui.compose.LocalWebPointerLayout
import com.retro99.base.ui.compose.LocalWindowWidthClass
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.base.ui.compose.WindowWidthClass
import com.retro99.books.domain.AudiobookDraft
import com.retro99.books.domain.UserShelf
import com.retro99.books.domain.model.BookType
import com.retro99.books.ui.list.BooksListIntent
import com.retro99.books.ui.list.BooksListScreenContent
import com.retro99.books.ui.list.BooksListViewState
import com.retro99.books.ui.list.ImportedBookToOpen
import com.retro99.books.ui.model.BookFilterState
import com.retro99.books.ui.model.BookQuickFilter
import io.github.vinceglb.filekit.PlatformFile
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

/** Exercises the first-book flow on the wide Library route and pins the restored filter column. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1440dp-h900dp-land-mdpi")
class LibraryFirstRunTest {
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

    private var getBooksOpened = 0
    private var addBooksOpened = 0
    private val firstBookLibrary = mutableListOf<Boolean>()
    private var openedBook: ImportedBookToOpen? = null

    private fun show(
        state: BooksListViewState,
        onIntent: (BooksListIntent) -> Unit = {},
        dropboxCards: (@Composable (Boolean) -> Unit)? = null,
    ) {
        compose.setContent {
            ParrotTheme {
                CompositionLocalProvider(
                    LocalWindowWidthClass provides WindowWidthClass.Expanded,
                    LocalWebPointerLayout provides true,
                ) {
                    BooksListScreenContent(
                        viewState = state,
                        searchFieldState = TextFieldState(),
                        intentDispatcher = IntentDispatcher { onIntent(it) },
                        onNavigateToGetBooks = { getBooksOpened++ },
                        onNavigateToAddBooks = { addBooksOpened++ },
                        dropboxCards = dropboxCards,
                        onFirstBookLibraryChanged = { firstBookLibrary += it },
                        onOpenImportedBook = { id, type -> openedBook = ImportedBookToOpen(id, type) },
                        // The web site header holds search and Add, so the screen shows no dock of its own.
                        searchText = "",
                    )
                }
            }
        }
    }

    @Test
    fun `an empty library opens Add books and still offers a file`() {
        show(BooksListViewState(isLoading = false))
        compose.onNodeWithText("Add your first book").assertIsDisplayed()
        compose.onAllNodesWithText("Choose a file").assertCountEquals(1)
        compose.onNodeWithText("Add books").assertIsDisplayed().performClick()
        assertEquals(1, addBooksOpened)
        compose.onAllNodesWithText("Catalogues").assertCountEquals(0)
        assertEquals(true, firstBookLibrary.last())
    }

    @Test
    fun `an empty library still shows connected Dropbox recovery`() {
        show(
            BooksListViewState(isLoading = false),
            dropboxCards = { firstBook -> if (firstBook) Text("Reconnect Dropbox") },
        )
        compose.onNodeWithText("Choose a file").assertIsDisplayed()
        compose.onNodeWithText("Reconnect Dropbox").assertIsDisplayed()
    }

    @Test
    fun `paste opens the existing text sheet from the empty Library`() {
        show(BooksListViewState(isLoading = false))
        compose.onNodeWithText("Paste text").assertIsDisplayed().performClick()
        compose.onNodeWithText("Read", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun `chosen first book asks for confirmation with the file name and storage context`() {
        val intents = mutableListOf<BooksListIntent>()
        show(
            BooksListViewState(isLoading = false, firstBookFiles = listOf(PlatformFile("/example.epub")), supportsCloudBackup = true),
            onIntent = { intents += it },
        )
        compose.onNodeWithText("Add this book?").assertIsDisplayed()
        compose.onNodeWithText("example.epub").assertIsDisplayed()
        compose.onNodeWithText("Parrot keeps a copy on this device.", substring = true).assertIsDisplayed()
        compose.onNodeWithText("If automatic uploads are enabled", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Add 1 book").performClick()
        assertEquals(1, intents.count { it == BooksListIntent.OnFirstBookImportConfirmed })
    }

    @Test
    fun `several tracks planned as one audiobook confirm one book`() {
        val tracks = listOf(PlatformFile("/Chapter 1.mp3"), PlatformFile("/Chapter 2.mp3"))
        show(
            BooksListViewState(
                isLoading = false,
                firstBookFiles = tracks,
                firstBookAudioDrafts = listOf(AudiobookDraft("Chapters", tracks, totalBytes = 0)),
            ),
        )
        compose.onNodeWithText("Add this book?").assertIsDisplayed()
        compose.onNodeWithText("Chapter 1.mp3").assertIsDisplayed()
        compose.onNodeWithText("Chapter 2.mp3").assertIsDisplayed()
        compose.onNodeWithText("Add 1 book").assertIsDisplayed()
    }

    @Test
    fun `cancelling the first book confirmation does not confirm an import`() {
        val intents = mutableListOf<BooksListIntent>()
        show(
            BooksListViewState(isLoading = false, firstBookFiles = listOf(PlatformFile("/example.epub"))),
            onIntent = { intents += it },
        )
        compose.onNodeWithText("Cancel").performClick()
        assertEquals(1, intents.count { it == BooksListIntent.OnFirstBookImportDismissed })
        assertEquals(0, intents.count { it == BooksListIntent.OnFirstBookImportConfirmed })
    }

    @Test
    fun `a successful first import can open that book while search is active`() {
        val book = BooksScreenshotTest.book
        val added = ImportedBookToOpen(book.uuid, BookType.EBOOK)
        val intents = mutableListOf<BooksListIntent>()
        show(
            BooksListViewState(
                isLoading = false,
                books = listOf(book),
                isSearchActive = true,
                searchQuery = "Unrelated title",
                firstBookAdded = added,
            ),
            onIntent = { intents += it },
        )
        compose.onNodeWithText("Added to your library").assertIsDisplayed()
        compose.onNodeWithText(book.title).assertIsDisplayed()
        compose.onNodeWithText("On this device").assertIsDisplayed()
        compose.onNodeWithText("Open book").performClick()
        assertEquals(added, openedBook)
        assertEquals(1, intents.count { it == BooksListIntent.OnFirstBookAddedDismissed })
    }

    @Test
    fun `an empty library shows no filter column and no sort or filter controls`() {
        show(BooksListViewState(isLoading = false))
        compose.onNodeWithText("Add your first book").assertIsDisplayed()
        compose.onAllNodesWithText("Filters").assertCountEquals(0)
        compose.onAllNodesWithText("Title", substring = true).assertCountEquals(0)
    }

    @Test
    fun `the filter controls come back with the first book`() {
        show(BooksListViewState(isLoading = false, books = listOf(BooksScreenshotTest.book)))
        compose.onAllNodesWithText("Add your first book").assertCountEquals(0)
        compose.onAllNodesWithText("Filters")[0].assertIsDisplayed()
        assertEquals(false, firstBookLibrary.last())
    }

    @Test
    fun `a filter with no results keeps No Books Match`() {
        show(
            BooksListViewState(
                isLoading = false,
                books = listOf(BooksScreenshotTest.book),
                filterState = BookFilterState(activeQuickFilters = setOf(BookQuickFilter.FAVORITES)),
            ),
        )
        compose.onNodeWithText("No Books Match Your Filters").assertIsDisplayed()
        compose.onAllNodesWithText("Add your first book").assertCountEquals(0)
    }
    @Test
    fun `an empty shelf tells the reader to open all books first`() {
        val intents = mutableListOf<BooksListIntent>()
        show(
            BooksListViewState(
                isLoading = false,
                books = listOf(BooksScreenshotTest.book),
                shelves = listOf(UserShelf("empty", "Empty shelf", emptyList())),
                filterState = BookFilterState(shelfId = "empty"),
            ),
            onIntent = { intents += it },
        )
        compose.onNodeWithText("Show all books, then select books and choose Add to shelf.").assertIsDisplayed()
        compose.onNodeWithText("Show all books").assertIsDisplayed().performClick()
        assert(BooksListIntent.OnShelfFilterSelected(null) in intents)
    }
}

package com.retro99.books.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.unit.Density
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.click
import androidx.compose.ui.test.centerY
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import com.retro99.analytics.api.Analytics
import com.retro99.analytics.testing.RecordingAnalytics
import com.retro99.base.server.LOCAL_SERVER_ID
import com.retro99.base.ui.IntentDispatcher
import com.retro99.base.ui.compose.LocalWindowWidthClass
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.base.ui.compose.WindowWidthClass
import com.retro99.catalogue.domain.CatalogueAddition
import com.retro99.books.domain.BookFinishMark
import com.retro99.books.domain.BookReadingState
import com.retro99.books.domain.UserShelf
import com.retro99.books.domain.model.BookHome
import com.retro99.books.ui.components.LibraryViews
import com.retro99.books.ui.list.BooksListIntent
import com.retro99.books.ui.list.BooksListScreenContent
import com.retro99.books.ui.list.BooksListViewState
import com.retro99.books.ui.list.LibraryView
import com.retro99.books.ui.list.LibraryGroup
import com.retro99.books.ui.list.restored
import com.retro99.books.ui.list.LocalShelfViews
import com.retro99.books.ui.list.ShelfViews
import com.retro99.books.ui.model.BookFilterState
import com.retro99.books.ui.model.BookListViewMode
import com.retro99.books.ui.model.BookQuickFilter
import com.retro99.books.ui.model.BookSortConfig
import com.retro99.books.ui.model.LinkedCopyUiModel
import com.retro99.books.ui.model.BookUiModel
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
import org.robolectric.annotation.GraphicsMode

/** The Combined design at Compact: what shows, and what each sheet's action does, in which order. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w390dp-h844dp-port-xxhdpi")
class PhoneLibraryScreenTest {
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

    private val one = BooksScreenshotTest.book
    private val other = one.copy(uuid = "b", title = "Emma")
    private val finished = BookFinishMark(finished = true, atMillis = 1L)
    private val twoStates = BooksListViewState(books = listOf(one, other), finishMarks = mapOf("b" to finished), isLoading = false, isCompact = true)

    private var state by mutableStateOf(BooksListViewState())
    private val intents = mutableListOf<BooksListIntent>()
    private var getBooks = 0
    private var addBooksPage = 0

    private var shown = false

    private var selectedView: LibraryView? = null
    private var additions by mutableStateOf(emptyList<CatalogueAddition>())
    private var shownAddition: String? = null

    private fun show(
        start: BooksListViewState,
        iosPhone: Boolean = false,
        fontScale: Float? = null,
        shelfViews: ShelfViews? = null,
    ) {
        state = start.copy(
            compactLibrary = true,
            libraryView = start.libraryView ?: if (start.filterState.shelfId != null) LibraryView.Shelves else LibraryView.restored(start.viewMode),
        )
        if (!shown) compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density.density, fontScale ?: density.fontScale),
                LocalShelfViews provides shelfViews,
            ) {
                ParrotTheme {
                    BooksListScreenContent(
                        viewState = state,
                        pendingAdditions = additions,
                        onEditionsSeen = { ids -> additions = additions.filterNot { it.libraryBookId in ids } },
                        onShowAllBooks = { shownAddition = it },
                        searchFieldState = remember { TextFieldState() },
                        intentDispatcher = IntentDispatcher { intent ->
                            intents += intent
                            state = when (intent) {
                                is BooksListIntent.OnLibraryViewShown -> state.copy(libraryView = intent.view, compactLibrary = intent.compactLibrary)
                                is BooksListIntent.OnLibraryGroupOpened -> state.copy(libraryGroup = intent.group)
                                is BooksListIntent.OnViewModeChanged -> state.copy(viewMode = intent.viewMode)
                                BooksListIntent.OnSearchActivated -> state.copy(isSearchActive = true, searchWholeLibrary = false)
                                is BooksListIntent.OnLibrarySearchScopeChanged -> state.copy(searchWholeLibrary = intent.wholeLibrary)
                                BooksListIntent.OnSearchClosed -> state.copy(isSearchActive = false, searchWholeLibrary = false)
                                else -> state
                            }
                        },
                        onNavigateToGetBooks = { getBooks++ },
                        onNavigateToAddBooks = { addBooksPage++ },
                        iosPhone = iosPhone,
                        onLibraryViewChanged = { selectedView = it },
                    )
                }
            }
        }
        shown = true
        compose.waitForIdle()
    }

    private fun openFilters() {
        compose.onNodeWithContentDescription("Sort", substring = true).performClick()
        compose.waitForIdle()
    }

    private fun openBrowse() {
        compose.onNodeWithContentDescription("Browse library,", substring = true).performClick()
        compose.waitForIdle()
    }

    private fun applyOptions() {
        compose.onNodeWithText("Apply ·", substring = true).performClick()
        compose.waitForIdle()
    }

    @Test
    fun scopedSearchUsesTheNamedShelfAndCanExpandWithoutClearingFilters() {
        show(twoStates.copy(
            shelves = listOf(UserShelf("s1", "Mine", listOf(one.uuid))),
            filterState = BookFilterState(shelfId = "s1", tag = "cosy"),
            bookTags = mapOf(one.uuid to listOf("cosy")),
        ))
        compose.onNodeWithContentDescription("Search your library").performClick()
        compose.onNodeWithContentDescription("Search books in Mine").assertIsDisplayed()
        compose.onNode(hasText("This shelf") and isSelectable()).assertIsSelected()
        compose.onNodeWithText("Whole library").performClick()
        compose.onNodeWithContentDescription("Search all books").assertIsDisplayed()
        compose.onNodeWithText("Filtered by cosy").assertIsDisplayed()
        compose.onNodeWithContentDescription("Close search").performClick()
        compose.onNodeWithContentDescription("Browse library, Mine").assertIsDisplayed()
    }

    @Test
    fun temporaryAllBooksVisitExplainsTheShelfUntilTheOrdinaryLibraryReturns() {
        val ordinary = twoStates.copy(viewMode = BookListViewMode.LIST)
        show(ordinary.allBooksVisit(one.uuid))
        compose.onNodeWithText("Showing All books for this visit").assertIsDisplayed()
        compose.onNodeWithText("Your Library filters are saved. Back returns to your previous view.").assertIsDisplayed()
        show(ordinary)
        compose.onAllNodesWithText("Showing All books for this visit").assertCountEquals(0)
    }

    @Test
    fun temporaryAllBooksVisitExplainsTheShelfWithAPlatformRenderer() {
        val platformRenderer = object : ShelfViews by platformShelfViews {
            override fun drawsShelf(viewMode: BookListViewMode) = true
        }
        show(twoStates.copy(viewMode = BookListViewMode.GRID).allBooksVisit(one.uuid), shelfViews = platformRenderer)
        compose.onNodeWithText("Showing All books for this visit").assertIsDisplayed()
    }

    @Test
    fun temporaryAllBooksVisitIdentifiesTheFocusedEditionWhenTitlesMatch() {
        val saved = one.copy(serverId = LOCAL_SERVER_ID, uuid = "saved")
        val neighbor = saved.copy(uuid = "older")
        val shelf = twoStates.copy(books = listOf(neighbor, saved), viewMode = BookListViewMode.LIST)
        additions = listOf(CatalogueAddition("profile", saved.uuid, saved.title, "Wikisource"))
        show(shelf.allBooksVisit(saved.uuid))
        compose.waitUntil(5_000) { additions.isEmpty() }
        compose.onNode(hasText(saved.title) and hasText("Wikisource", substring = true)).assertIsDisplayed().performClick()
        assertEquals(saved.uuid, intents.filterIsInstance<BooksListIntent.OnBookClicked>().last().bookUuid)
        show(shelf)
        compose.onAllNodesWithText("Wikisource", substring = true).assertCountEquals(0)
    }

    @Test
    fun favoritesShelfWithAHiddenAdditionNamesTheActiveFilter() {
        val saved = one.copy(serverId = LOCAL_SERVER_ID, uuid = "saved")
        additions = listOf(CatalogueAddition("profile", saved.uuid, saved.title, "Wikisource"))
        show(twoStates.copy(books = listOf(saved), filterState = BookFilterState(activeQuickFilters = setOf(BookQuickFilter.FAVORITES))))
        compose.onNodeWithText("Show in All books").assertIsDisplayed()
        compose.onNodeWithText("Filtered by Favorites").assertIsDisplayed()
        compose.onNodeWithText("Dismiss").performClick()
        compose.onNodeWithText("Filtered by Favorites").assertIsDisplayed()
    }

    @Test
    fun hiddenAdditionWithCombinedRestrictionsNamesTheActiveFilters() {
        val saved = one.copy(serverId = LOCAL_SERVER_ID, uuid = "saved")
        additions = listOf(CatalogueAddition("profile", saved.uuid, saved.title, "Wikisource"))
        val filters = BookFilterState(activeQuickFilters = setOf(BookQuickFilter.FAVORITES, BookQuickFilter.HAS_EBOOK))
        show(twoStates.copy(books = listOf(saved), filterState = filters, sortConfig = BookSortConfig(BookSortOption.TITLE)))
        compose.onNodeWithText("Show in All books").assertIsDisplayed()
        compose.onNodeWithText("Filtered by Favorites · eBook").assertIsDisplayed()
    }

    @Test
    fun revealedCatalogueShelfShowsTheSavedRowAmongOtherBooksAndOpensItsExactCopy() {
        val group = BookUiModel.StorytellerBook(
            uuid = "primary", serverId = "remote-server", serverType = null, title = one.title, description = null,
            coverUrl = null, subtitle = null, authors = emptyList(), series = emptyList(), tags = emptyList(),
            statusName = null, rating = null, publicationDate = null, dateAdded = null,
            hasEbook = true, hasAudiobook = false, hasReadaloud = false,
            ebookFilepath = null, audiobookFilepath = null, readaloudFilepath = null,
            linkedCopies = listOf(LinkedCopyUiModel("library:saved", LOCAL_SERVER_ID, "saved", one.title, BookHome.ThisDevice, true, false, false, true)),
        )
        val neighbors = List(48) { n -> one.copy(uuid = "other-$n", title = "Other book $n") }
        val shelf = BooksListViewState(books = neighbors + group, viewMode = BookListViewMode.LIST,
            sortConfig = BookSortConfig(BookSortOption.TITLE, com.retro99.books.ui.model.SortDirection.ASCENDING), isLoading = false)
        fun tapResult(): BooksListIntent.OnBookClicked {
            compose.onNodeWithText(group.title).assertIsDisplayed().performClick()
            return intents.filterIsInstance<BooksListIntent.OnBookClicked>().last()
        }
        show(shelf.copy(revealedBookId = "saved"))
        compose.onAllNodesWithText("Back to shelf").assertCountEquals(0)
        compose.onAllNodesWithText("Catalogues").assertCountEquals(0)
        val focused = tapResult()
        assertEquals(LOCAL_SERVER_ID to "saved", focused.serverId to focused.bookUuid)
        assertEquals("/book/saved", focused.link)
        show(shelf.copy(isSearchActive = true, searchQuery = "Pride"))
        val ordinary = tapResult()
        assertEquals(group.serverId to group.uuid, ordinary.serverId to ordinary.bookUuid)
        assertEquals("/book/remote-server/primary", ordinary.link)
    }

    @Test
    fun hiddenAdditionsAreGroupedAndSeeingOneLeavesANamedDismissibleNotice() {
        val first = one.copy(serverId = LOCAL_SERVER_ID, uuid = "first", title = "Emma")
        val second = one.copy(serverId = LOCAL_SERVER_ID, uuid = "second", title = "Persuasion")
        val shelf = BooksListViewState(
            books = listOf(first, second), isLoading = false, isCompact = true,
            filterState = BookFilterState(activeQuickFilters = setOf(BookQuickFilter.FAVORITES)),
            viewMode = BookListViewMode.LIST,
        )
        additions = listOf(first, second).map { CatalogueAddition("profile", it.uuid, it.title, "Wikisource") }
        show(shelf)
        compose.onNodeWithText("2 books were added").assertIsDisplayed()
        compose.onNodeWithText("Show in All books").performClick()
        assertEquals("first", shownAddition)
        show(shelf.copy(favoriteBookUuids = setOf("first")))
        compose.onNodeWithText("Emma").assertIsDisplayed()
        compose.waitUntil(5_000) { additions.none { it.libraryBookId == "first" } }
        compose.onNodeWithText("“Persuasion” was added").assertIsDisplayed()
        compose.onNodeWithText("The Wikisource edition is outside your current Library view.").assertIsDisplayed()
        compose.onNodeWithText("Dismiss").performClick()
        compose.onAllNodesWithText("Show in All books").assertCountEquals(0)
        assertTrue(additions.isEmpty())
    }

    @Test
    fun iphoneUsesTheSharedBrowseAndFilterSheets() {
        show(twoStates, iosPhone = true)
        compose.onAllNodesWithText("Series").assertCountEquals(0)
        openBrowse()
        compose.onNodeWithText("Shelves").assertIsDisplayed()
        compose.onNodeWithText("Authors").assertIsDisplayed()
        compose.onNodeWithText("Series").performClick()
        assertEquals(LibraryView.Series, selectedView)
        openFilters()
        compose.onNodeWithText("Reading state").assertIsDisplayed()
    }

    @Test
    fun `the screen tells the view model it is Compact`() {
        show(twoStates)
        assertTrue(BooksListIntent.OnCompactChanged(true) in intents)
    }

    @Test
    fun `a first book opens below a single compact toolbar`() {
        show(BooksListViewState(books = listOf(one), isLoading = false, isCompact = true))
        compose.onNodeWithContentDescription("Browse library, All books").assertIsDisplayed()
        compose.onAllNodesWithText("All books · 1 book", substring = true).assertCountEquals(0)
        compose.onAllNodesWithText("Not started", substring = true).assertCountEquals(0)
    }

    @Test
    fun `an active filter is named and the sheet previews the match count`() {
        show(BooksListViewState(books = listOf(one, other), filterState = BookFilterState(tag = "cosy"), bookTags = mapOf(one.uuid to listOf("cosy")), isLoading = false, isCompact = true))
        compose.onNodeWithText("Filtered by cosy").assertIsDisplayed()
        openFilters()
        compose.onNodeWithText("Apply · 1 book").assertIsDisplayed()
    }

    @Test
    fun `the current sort is shown inside the sheet`() {
        show(twoStates.copy(sortConfig = BookSortConfig(BookSortOption.AUTHOR)))
        compose.onAllNodesWithText("Sorted by", substring = true).assertCountEquals(0)
        openFilters()
        compose.onNode(hasText("Author") and isSelectable()).assertIsSelected()
    }

    @Test
    fun `two states show no chip row and the states live in the sheet`() {
        show(twoStates)
        compose.onAllNodesWithText("All books 2").assertCountEquals(0)
        openFilters()
        compose.onNodeWithText("Reading state").assertIsDisplayed()
        compose.onNode(hasText("Not started") and hasRole(Role.RadioButton)).assertIsDisplayed()
        compose.onNode(hasText("Finished") and hasRole(Role.RadioButton)).assertIsDisplayed()
    }

    @Test
    fun `an opened shelf shows its name and a toolbar arrow back to Shelves`() {
        show(BooksListViewState(books = listOf(one), shelves = listOf(UserShelf("s1", "Mine", listOf(one.uuid))), filterState = BookFilterState(shelfId = "s1"), isLoading = false, isCompact = true))
        compose.onNodeWithContentDescription("Browse library, Mine").assertIsDisplayed()
        compose.onNodeWithContentDescription("Back to Shelves").performClick()
        assertTrue(BooksListIntent.OnShelfFilterSelected(null) in intents)
    }

    @Test
    fun `a reading state is applied only after Apply`() {
        show(twoStates)
        openFilters()
        compose.onNode(hasText("Finished") and hasRole(Role.RadioButton)).performClick()
        assertTrue(intents.none { it is BooksListIntent.OnLibraryOptionsApplied })
        applyOptions()
        assertEquals(BookReadingState.Finished, intents.filterIsInstance<BooksListIntent.OnLibraryOptionsApplied>().single().state)
    }

    @Test
    fun `a reading state can be cleared from the summary`() {
        show(twoStates.copy(stateFilter = BookReadingState.Finished))
        compose.onNodeWithText("Filtered by Finished").assertIsDisplayed()
        compose.onNodeWithText("Clear filters").performClick()
        assertTrue(BooksListIntent.OnClearAllFilters in intents)
    }

    @Test
    fun `All books is the visible title`() {
        show(twoStates)
        compose.onNode(isHeading() and hasText("All books")).assertIsDisplayed()
        listOf("On your shelf", "New shelf", "Filters", "Select").forEach {
            compose.onAllNodesWithText(it).assertCountEquals(0)
        }
    }

    @Test
    fun `the toolbar icons and the sheet layout choices are labelled`() {
        show(twoStates)
        compose.onNodeWithContentDescription("Search your library").assertIsDisplayed().assert(hasRole(Role.Button))
        compose.onNodeWithContentDescription("Add books").assertIsDisplayed().assert(hasRole(Role.Button))
        compose.onNodeWithContentDescription("Sort", substring = true).assertIsDisplayed().assert(hasRole(Role.Button))
        openFilters()
        compose.onNode(hasText("Grid") and hasRole(Role.RadioButton)).performScrollTo().assertIsSelected()
    }

    @Test
    fun `Shelves stays in navigation inside a filtered shelf`() {
        show(twoStates.copy(stateFilter = BookReadingState.Finished))
        openBrowse()
        compose.onNodeWithText("Shelves").assertIsDisplayed()
    }

    @Test
    fun `the scope and toolbar stay pinned while the list and grid scroll`() {
        val books = List(60) { one.copy(uuid = "book-$it", title = "Book $it") }
        for (mode in listOf(BookListViewMode.LIST, BookListViewMode.GRID)) {
            show(BooksListViewState(books = books, shelves = listOf(UserShelf("s1", "Mine", emptyList())), viewMode = mode, isLoading = false, isCompact = true))
            compose.onNode(hasScrollToIndexAction()).performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 3000f) }
            compose.waitForIdle()
            compose.onNodeWithContentDescription("Sort", substring = true).assertIsDisplayed()
            compose.onNodeWithContentDescription("Browse library, All books").assertIsDisplayed()
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h740dp-port-xxhdpi")
    fun groupedDetailsShareBackAndSelectWhileOverviewsHaveNoBack() {
        val series = com.retro99.books.ui.model.SeriesUiModel("s", "Novels", 1.0)
        show(twoStates.copy(books = listOf(one.copy(series = listOf(series)), other)))
        compose.onAllNodesWithContentDescription("Back to", substring = true).assertCountEquals(0)
        val cases = listOf(
            Triple("Shelves", "Finished", "1 book"),
            Triple("Authors", "Jane Austen", "2 books"),
            Triple("Series", "Novels", "1 book"),
        )
        for ((view, group, count) in cases) {
            openBrowse()
            compose.onNodeWithText(view).performClick()
            compose.onAllNodesWithContentDescription("Back to", substring = true).assertCountEquals(0)
            compose.onNodeWithContentDescription("Open $group, $count").performClick()
            val back = compose.onNodeWithContentDescription("Back to $view")
            val title = compose.onNodeWithContentDescription("Browse library, $group")
            val backBounds = back.assertIsDisplayed().getUnclippedBoundsInRoot()
            val titleBounds = title.assertIsDisplayed().getUnclippedBoundsInRoot()
            assertTrue(backBounds.right <= titleBounds.left)
            val verticalDifference = backBounds.top + backBounds.bottom - titleBounds.top - titleBounds.bottom
            assertTrue(kotlin.math.abs(verticalDifference.value) <= 1f)
            compose.onAllNodesWithText("Select books").assertCountEquals(0)
            openBrowse()
            compose.onNodeWithText("Select books").performScrollTo().assertIsDisplayed().performClick()
            assertTrue(BooksListIntent.OnSelectionModeEntered in intents)
            intents.clear()
            back.performClick()
            compose.onNodeWithContentDescription("Browse library, $view").assertIsDisplayed()
            compose.onAllNodesWithContentDescription("Back to", substring = true).assertCountEquals(0)
        }
    }

    @Test
    fun authorsUsesGroupedPreviews() {
        show(twoStates.copy(viewMode = BookListViewMode.GRID))
        openBrowse()
        compose.onNodeWithText("Authors").performClick()
        compose.onNodeWithContentDescription("Browse library, Authors").assertIsDisplayed()
        compose.onNodeWithContentDescription("Open Jane Austen, 2 books").assertIsDisplayed()
    }

    @Test
    fun layoutChangesKeepTheAuthorsView() {
        show(twoStates.copy(viewMode = BookListViewMode.AUTHORS))
        openFilters()
        compose.onNode(hasText("List") and hasRole(Role.RadioButton)).performScrollTo().performClick()
        applyOptions()
        compose.onNodeWithContentDescription("Browse library, Authors").assertIsDisplayed()
        assertEquals(BookListViewMode.LIST, intents.filterIsInstance<BooksListIntent.OnLibraryOptionsApplied>().single().layout)
    }

    @Test
    fun compactWebUsesTheSharedToolbar() {
        show(twoStates.copy(viewMode = BookListViewMode.AUTHORS), shelfViews = platformShelfViews)
        compose.onNodeWithContentDescription("Browse library, Authors").assertIsDisplayed()
        compose.onNodeWithText("Platform List").assertDoesNotExist()
    }

    @Test
    fun layoutChangesKeepTheShelvesView() {
        show(twoStates.copy(viewMode = BookListViewMode.SHELVES))
        openFilters()
        compose.onNode(hasText("Grid") and hasRole(Role.RadioButton)).performScrollTo().performClick()
        applyOptions()
        compose.onNodeWithContentDescription("Browse library, Shelves").assertIsDisplayed()
        assertEquals(BookListViewMode.GRID, intents.filterIsInstance<BooksListIntent.OnLibraryOptionsApplied>().single().layout)
    }

    private val platformShelfViews = object : ShelfViews {
        override fun drawsShelf(viewMode: BookListViewMode) = false

        @Composable
        override fun SelectionBar(viewState: BooksListViewState, intentDispatcher: IntentDispatcher<BooksListIntent>, modifier: Modifier) = Unit

        @Composable
        override fun ViewSwitch(viewMode: BookListViewMode, onViewModeChanged: (BookListViewMode) -> Unit) {
            TextButton(onClick = { onViewModeChanged(BookListViewMode.LIST) }) { Text("Platform List") }
        }

        @Composable
        override fun Shelf(
            viewState: BooksListViewState,
            intentDispatcher: IntentDispatcher<BooksListIntent>,
            topContent: @Composable () -> Unit,
            toolbar: @Composable () -> Unit,
            wide: Boolean,
        ) = Unit
    }

    // Shelves view

    @Test
    fun `the Shelves view groups by state and a heading opens the shelf`() {
        show(twoStates.copy(viewMode = BookListViewMode.SHELVES))
        compose.onNodeWithContentDescription("Open Not started, 1 book").assertIsDisplayed().performClick()
        assertTrue(BooksListIntent.OnLibraryGroupOpened(LibraryGroup.ReadingState(BookReadingState.NotStarted)) in intents)
        compose.onNodeWithContentDescription("Browse library, Not started").assertIsDisplayed()
    }

    @Test
    fun `reading filters narrow shelf previews without opening a different view`() {
        show(twoStates.copy(viewMode = BookListViewMode.SHELVES, stateFilter = BookReadingState.Finished))
        compose.onNodeWithContentDescription("Browse library, Shelves").assertIsDisplayed()
        compose.onNodeWithText("Filtered by Finished").assertIsDisplayed()
        compose.onNodeWithContentDescription("Open Finished, 1 book").assertIsDisplayed()
    }

    @Test
    fun `a long press on a cover in a row starts selecting with that book`() {
        show(twoStates.copy(viewMode = BookListViewMode.SHELVES))
        compose.onNodeWithText(one.title).performTouchInput { longClick() }
        compose.waitForIdle()
        assertTrue(BooksListIntent.OnSelectionStarted(one.uuid) in intents)
    }

    @Test
    fun `a cover in a row offers open and select to a screen reader`() {
        show(twoStates.copy(viewMode = BookListViewMode.SHELVES))
        val actions = compose.onNodeWithText(one.title).fetchSemanticsNode().config
        assertTrue(SemanticsActions.OnClick in actions)
        assertTrue(SemanticsActions.OnLongClick in actions)
    }

    @Test
    fun `selecting from Shelves keeps the preview groups and removes their open actions`() {
        show(twoStates.copy(viewMode = BookListViewMode.SHELVES, isSelecting = true, selectedBookUuids = setOf(one.uuid)))
        compose.onNodeWithText("1 selected").assertIsDisplayed()
        compose.onAllNodesWithContentDescription("Open Not started, 1 book").assertCountEquals(0)
        compose.onNodeWithText("Selecting from Shelves").assertIsDisplayed()
        compose.onAllNodesWithContentDescription("Sort", substring = true).assertCountEquals(0)
    }

    // The chip row's place

    @Test
    fun `leaving selection from the Shelves view keeps the place`() {
        val books = List(60) { one.copy(uuid = "book-$it", title = "Book $it") }
        val shelves = List(12) { UserShelf("s$it", "Shelf $it", listOf("book-$it")) }
        val start = BooksListViewState(books = books, shelves = shelves, viewMode = BookListViewMode.SHELVES, isLoading = false, isCompact = true)
        show(start)
        compose.onAllNodes(hasScrollToIndexAction()).onFirst().performScrollToIndex(9)
        compose.waitForIdle()
        val heading = compose.onNodeWithContentDescription("Open Shelf 6, 1 book")
        val before = heading.getUnclippedBoundsInRoot().top
        show(start.copy(isSelecting = true, selectedBookUuids = setOf("book-6")))
        show(start)
        assertEquals(before, heading.getUnclippedBoundsInRoot().top)
    }

    @Test
    fun `a new chip on the way back from a book keeps the place`() {
        val books = List(60) { one.copy(uuid = "b$it", title = "Book ${it.toString().padStart(2, '0')}") }
        val marks = (0 until 30).associate { "b$it" to finished }
        state = BooksListViewState(books = books, finishMarks = marks, isLoading = false, isCompact = true, viewMode = BookListViewMode.GRID, stateFilter = BookReadingState.Finished)
        var library by mutableStateOf(true)
        compose.setContent {
            ParrotTheme {
                val holder = rememberSaveableStateHolder()
                if (library) holder.SaveableStateProvider("library") {
                    BooksListScreenContent(viewState = state, searchFieldState = TextFieldState(), intentDispatcher = IntentDispatcher {})
                }
            }
        }
        compose.waitForIdle()
        compose.onAllNodes(hasScrollToIndexAction()).onFirst().performScrollToIndex(20)
        val before = compose.onNodeWithText("Book 18").getUnclippedBoundsInRoot().top
        library = false
        compose.waitForIdle()
        // The book read has a Reading chip come in ahead of the selected one.
        state = state.copy(books = books.map { if (it.uuid == "b59") it.copy(lastOpenedAt = "2026-11-02T10:00:00Z") else it })
        library = true
        compose.waitForIdle()
        assertEquals(before, compose.onNodeWithText("Book 18").getUnclippedBoundsInRoot().top)
    }

    private fun manyShelves(mode: BookListViewMode): BooksListViewState {
        val books = List(12) { one.copy(uuid = "book-$it", title = "Book $it") }
        return BooksListViewState(
            books = books,
            shelves = books.mapIndexed { i, book -> UserShelf("s$i", "Shelf $i", listOf(book.uuid)) },
            viewMode = mode,
            isLoading = false,
            isCompact = true,
        )
    }

    @Test
    fun `a shelf picked from the Shelves view shows in the line`() {
        val start = manyShelves(BookListViewMode.SHELVES)
        show(start.copy(filterState = BookFilterState(shelfId = "s9"), viewMode = BookListViewMode.GRID))
        compose.onNodeWithContentDescription("Browse library, Shelf 9").assertIsDisplayed()
    }

    // Add

    @Test
    fun `Add opens the Add books page and no sheet`() {
        show(twoStates)
        compose.onNodeWithContentDescription("Add books").performClick()
        assertEquals(1, addBooksPage)
        compose.onAllNodesWithText("From this device").assertCountEquals(0)
        assertEquals(0, getBooks)
    }

    @Test
    fun `a sort alone shows no badge and applies from the sheet`() {
        val onShelf = twoStates.copy(shelves = listOf(UserShelf("s1", "Mine", listOf(one.uuid))), filterState = BookFilterState(shelfId = "s1"), sortConfig = BookSortConfig(BookSortOption.AUTHOR))
        show(onShelf)
        compose.onAllNodes(hasStateDescription("1 filter on")).assertCountEquals(0)
        compose.onNodeWithContentDescription("Sort", substring = true).performClick()
        compose.waitForIdle()
        compose.onNode(hasText("Sort by") and isHeading()).assertIsDisplayed()
        compose.onNodeWithText("Shelf order").assertIsDisplayed()
        compose.onAllNodesWithText("Clear filters").assertCountEquals(0)
        compose.onNodeWithText("Rating").performScrollTo().performClick()
        applyOptions()
        assertEquals(onShelf.sortConfig.copy(option = BookSortOption.RATING), intents.filterIsInstance<BooksListIntent.OnLibraryOptionsApplied>().single().sort)
    }

    @Test
    fun `Sort and filter shares one sheet and Apply closes it`() {
        show(twoStates)
        openFilters()
        compose.onNode(hasText("Sort & filter") and isHeading()).assertIsDisplayed()
        compose.onNodeWithText("Sort by").assertIsDisplayed()
        // The source section folds into "More filters" (QA-BUG-2266).
        compose.onAllNodesWithText("Library source").assertCountEquals(0)
        compose.onNodeWithText("More filters").performScrollTo().performClick()
        compose.onNodeWithText("Library source").performScrollTo().assertIsDisplayed()
        compose.onAllNodesWithText("Clear filters").assertCountEquals(0)
        applyOptions()
        compose.waitForIdle()
        compose.onNodeWithText("Apply ·", substring = true).assertDoesNotExist()
    }

    @Test
    fun `Clear filters in the sheet leaves the sort`() {
        val sort = BookSortConfig(BookSortOption.AUTHOR)
        show(twoStates.copy(sortConfig = sort, filterState = BookFilterState(tag = "cosy"), bookTags = mapOf(one.uuid to listOf("cosy"))))
        openFilters()
        compose.onAllNodesWithText("Clear filters").onLast().performClick()
        applyOptions()
        val applied = intents.filterIsInstance<BooksListIntent.OnLibraryOptionsApplied>().single()
        assertEquals(BookFilterState(), applied.filter)
        assertEquals(sort, applied.sort)
    }

    @Test
    fun `All books offers Select in Browse`() {
        show(twoStates)
        compose.onAllNodesWithText("Select books").assertCountEquals(0)
        openBrowse()
        compose.onNodeWithText("Select books").performScrollTo().assertIsDisplayed().performClick()
        compose.waitForIdle()
        assertTrue(BooksListIntent.OnSelectionModeEntered in intents)
    }

    @Test
    fun `Select hides with nothing to select`() {
        show(twoStates.copy(filterState = BookFilterState(activeQuickFilters = setOf(BookQuickFilter.FAVORITES))))
        openBrowse()
        compose.onAllNodesWithText("Select books").assertCountEquals(0)
    }

    @Test
    @Config(qualifiers = "w360dp-h740dp-port-mdpi")
    fun `the last author preview stays tappable above the selection footer`() {
        val books = (10..20).map { number ->
            one.copy(uuid = "book-$number", title = "Book $number", author = "Author $number")
        }
        val last = books.last()
        show(
            twoStates.copy(
                books = books, viewMode = BookListViewMode.AUTHORS, isSelecting = true,
                selectedBookUuids = setOf(books.first().uuid),
            ),
            fontScale = 1.3f,
        )
        val previews = compose.onNode(hasScrollToIndexAction()).performScrollToIndex(books.size)
        val preview = compose.onNodeWithText(last.title).assertIsDisplayed()
        val action = compose.onNodeWithText("Add to shelf").assertIsDisplayed()
        assertTrue(previews.getUnclippedBoundsInRoot().bottom < action.getUnclippedBoundsInRoot().top)
        assertTrue(preview.getUnclippedBoundsInRoot().bottom < action.getUnclippedBoundsInRoot().top)
        preview.performTouchInput { click() }
        assertTrue(BooksListIntent.OnSelectionToggled(last.uuid) in intents)
    }

    @Test
    fun `Whole library search offers no shelf removal for an off shelf selection`() {
        show(
            twoStates.copy(
                shelves = listOf(UserShelf("mine", "My shelf", listOf(one.uuid))),
                filterState = BookFilterState(shelfId = "mine"),
                isSearchActive = true, searchWholeLibrary = true, searchQuery = other.title,
                isSelecting = true, selectedBookUuids = setOf(other.uuid),
            ),
        )
        compose.onNodeWithContentDescription("More").performClick()
        compose.onNodeWithText("Play next").assertIsDisplayed()
        compose.onAllNodesWithText("Remove from shelf").assertCountEquals(0)
        compose.onAllNodesWithText("Remove from My shelf…").assertCountEquals(0)
    }

    @Test
    fun `Whole library selection confirms only the books that are on the shelf`() {
        show(
            twoStates.copy(
                books = listOf(one.copy(title = "Matched first"), other.copy(title = "Matched second")),
                shelves = listOf(UserShelf("mine", "My shelf", listOf(one.uuid))),
                filterState = BookFilterState(shelfId = "mine"),
                isSearchActive = true, searchWholeLibrary = true, searchQuery = "Matched",
                isSelecting = true, selectedBookUuids = setOf(one.uuid, other.uuid),
            ),
        )
        compose.onNodeWithContentDescription("More").performClick()
        compose.onNodeWithText("Remove from My shelf…").performClick()
        compose.onNodeWithText("Remove 1 book from My shelf?").assertIsDisplayed()
        compose.onNodeWithText("Cancel").performClick()
        assertTrue(intents.none { it is BooksListIntent.OnBulkRemoveFromShelf })
        compose.onNodeWithContentDescription("More").performClick()
        compose.onNodeWithText("Remove from My shelf…").performClick()
        compose.onNodeWithText("Remove").performClick()
        val removal = intents.filterIsInstance<BooksListIntent.OnBulkRemoveFromShelf>().single()
        assertEquals("mine", removal.shelfId)
        assertEquals(setOf(one.uuid), removal.bookUuids)
    }

    @Test
    fun `New shelf lives in the Shelves view and opens its sheet with the smart row`() {
        show(twoStates.copy(viewMode = BookListViewMode.SHELVES))
        compose.onNodeWithText("0 shelves").assertIsDisplayed()
        compose.onNodeWithText("New shelf").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Make a smart shelf").assertExists()
    }

    @Test
    fun `the Sort and filter sheet no longer offers New shelf`() {
        show(twoStates)
        openFilters()
        compose.onAllNodesWithText("New shelf").assertCountEquals(0)
    }

    // Sort & filter draws the full 48 high, so there is no area outside the drawn pill to tap. Each edge point
    // (clear of the round corners) must open the sheet: the pill must not clip its hits inside the 48 box.
    private fun tapSortAndFilter(point: androidx.compose.ui.test.TouchInjectionScope.() -> Offset) {
        show(twoStates)
        val size = compose.onNodeWithContentDescription("Sort", substring = true).getUnclippedBoundsInRoot()
        assertTrue("Sort & filter is at least 48 high", (size.bottom - size.top).value >= 47.5f)
        compose.onNodeWithContentDescription("Sort", substring = true).performTouchInput { click(point()) }
        compose.waitForIdle()
        compose.onNode(hasText("Sort & filter") and isHeading()).assertIsDisplayed()
    }

    @Test
    fun `a tap on the left edge of Sort and filter opens it`() = tapSortAndFilter { Offset(2.dp.toPx(), centerY) }

    @Test
    fun `a tap on the right edge of Sort and filter opens it`() = tapSortAndFilter { Offset(width - 2.dp.toPx(), centerY) }

    @Test
    fun `a tap on the top edge of Sort and filter opens it`() = tapSortAndFilter { Offset(centerX, 2.dp.toPx()) }

    @Test
    fun `a tap on the bottom edge of Sort and filter opens it`() = tapSortAndFilter { Offset(centerX, height - 2.dp.toPx()) }

    @Test
    fun `the filter target is 48 dp and the Shelves overview offers selection in Browse`() {
        show(twoStates.copy(viewMode = BookListViewMode.SHELVES))
        val sort = compose.onNodeWithContentDescription("Sort", substring = true).getUnclippedBoundsInRoot()
        assertTrue("Sort and filter has a 48 dp target", (sort.bottom - sort.top) >= 47.5.dp && (sort.right - sort.left) >= 47.5.dp)
        openBrowse()
        compose.onNodeWithText("Select books").performClick()
        assertTrue(BooksListIntent.OnSelectionModeEntered in intents)
    }

    @Test
    fun browseAndAddUseTheSameRow() {
        show(twoStates)
        val add = compose.onNodeWithContentDescription("Add books").getUnclippedBoundsInRoot()
        val browse = compose.onNodeWithContentDescription("Browse library, All books").getUnclippedBoundsInRoot()
        assertTrue(browse.right <= add.left)
        assertTrue(browse.top < add.bottom && add.top < browse.bottom)
        compose.onNodeWithContentDescription("Library view").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w320dp-h640dp-port-mdpi")
    fun selectedLibraryViewIsVisibleWhenTheChipRowOverflows() {
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 1.3f)) {
                ParrotTheme {
                    Box(Modifier.width(200.dp).testTag("view viewport")) {
                        LibraryViews(selected = LibraryView.All, onSelected = {})
                    }
                }
            }
        }
        val viewport = compose.onNodeWithTag("view viewport").getUnclippedBoundsInRoot()
        val all = compose.onNode(hasText("All") and isSelectable()).assertIsSelected().getUnclippedBoundsInRoot()
        assertTrue("Selected All at $all is outside the view viewport $viewport", all.right <= viewport.right && all.left >= viewport.left)
        compose.onNode(hasText("All") and isSelectable()).assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w402dp-h1550dp-port-mdpi")
    fun iphoneLibraryBooksHaveAFullWidthColumnAtAccessibilityTextSize() {
        show(twoStates.copy(viewMode = BookListViewMode.GRID), iosPhone = true, fontScale = 2f)

        val emma = compose.onNodeWithText("Emma").getUnclippedBoundsInRoot()
        val pride = compose.onNodeWithText(one.title).getUnclippedBoundsInRoot()
        assertEquals(emma.left, pride.left)
        assertTrue("The books must be on separate rows", emma.bottom <= pride.top || pride.bottom <= emma.top)
    }

    @Test
    @Config(qualifiers = "w402dp-h760dp-port-mdpi")
    fun iphoneLibrarySearchFitsAtAccessibilityTextSize() {
        show(twoStates, iosPhone = true, fontScale = 2f)
        compose.onNodeWithContentDescription("Search your library").performClick()
        compose.onNodeWithContentDescription("Search all books").assertIsDisplayed()
        compose.onNodeWithContentDescription("Close search").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-port-xxhdpi")
    fun `the whole top bar fits on a 360 phone`() {
        show(twoStates)
        val screen = compose.onRoot().getUnclippedBoundsInRoot().right
        listOf("Browse library,", "Search your library", "Sort", "Add books").forEach {
            val b = compose.onNodeWithContentDescription(it, substring = true).assertIsDisplayed().getUnclippedBoundsInRoot()
            assertTrue("$it ends at ${b.right} on a $screen window", b.right <= screen && b.left >= 0.dp)
        }
        val row = listOf("Browse library,", "Search your library", "Sort", "Add books").map { compose.onNodeWithContentDescription(it, substring = true).getUnclippedBoundsInRoot() }
        assertTrue("controls overlap", row.zipWithNext().all { (a, b) -> a.right <= b.left })
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-port-xxhdpi")
    fun `display choices live in the compact sheet at 360 dp`() {
        show(twoStates)
        openFilters()
        compose.onNodeWithText("Full book lists").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Apply ·", substring = true).assertIsDisplayed()
    }

    // QA-BUG-0126: the Fold 3 cover screen is 320 dp wide.
    @Test
    @Config(qualifiers = "w320dp-h740dp-port-xxhdpi")
    fun `on a 320 dp cover screen every control fits and the sheet opens`() {
        show(twoStates)
        val screen = compose.onRoot().getUnclippedBoundsInRoot().right
        assertEquals(320f, screen.value, 0.5f)
        listOf("Browse library,", "Search your library", "Sort", "Add books").forEach {
            val b = compose.onNodeWithContentDescription(it, substring = true).assertIsDisplayed().getUnclippedBoundsInRoot()
            assertTrue("$it ends at ${b.right} on a $screen window", b.right <= screen && b.left >= 0.dp)
        }
        val row = listOf("Browse library,", "Search your library", "Sort", "Add books").map { compose.onNodeWithContentDescription(it, substring = true).getUnclippedBoundsInRoot() }
        assertTrue("controls overlap", row.zipWithNext().all { (a, b) -> a.right <= b.left })
        openFilters()
        compose.onNodeWithText("Apply ·", substring = true).assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w356dp-h640dp-port-xxhdpi")
    fun `New shelf is reachable in the Shelves view on narrow phones`() {
        show(twoStates.copy(viewMode = BookListViewMode.SHELVES))
        compose.onNodeWithText("New shelf").assertIsDisplayed().performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Make a smart shelf").assertExists()
    }

    @Test
    fun `In progress is not offered at Compact and a stored one shows no badge`() {
        show(twoStates.copy(filterState = BookFilterState(activeQuickFilters = setOf(BookQuickFilter.IN_PROGRESS))))
        compose.onAllNodes(hasStateDescription("1 filter on")).assertCountEquals(0)
        openFilters()
        compose.onAllNodesWithText("In progress").assertCountEquals(0)
        compose.onNodeWithText("Apply ·", substring = true).assertIsDisplayed()
    }

    @Test
    fun `a filter shows its count on the toolbar and is named in the summary`() {
        show(twoStates.copy(filterState = BookFilterState(tag = "cosy"), bookTags = mapOf(one.uuid to listOf("cosy"))))
        compose.onNodeWithContentDescription("Sort and filter books, 1 active").assertIsDisplayed()
        compose.onNodeWithText("Filtered by cosy").assertIsDisplayed()
    }

    @Test
    fun `a selected state counts what shows`() {
        val cosy = twoStates.copy(
            books = twoStates.books + other.copy(uuid = "c", title = "Dune"),
            stateFilter = BookReadingState.NotStarted,
            filterState = BookFilterState(tag = "cosy"),
            bookTags = mapOf(one.uuid to listOf("cosy")),
        )
        show(cosy)
        compose.onNodeWithText("Filtered by Not started · cosy").assertIsDisplayed()
        openFilters()
        compose.onNode(hasText("Not started") and hasRole(Role.RadioButton)).assertIsSelected()
    }

    // Empty

    @Test
    fun `an empty library has one file action and no search or add toolbar`() {
        show(BooksListViewState(isLoading = false, isCompact = true))
        compose.onNodeWithText("Add your first book").assertIsDisplayed()
        compose.onNodeWithText("Choose a file").assertIsDisplayed()
        compose.onAllNodesWithText("Choose a file").assertCountEquals(1)
        compose.onAllNodesWithContentDescription("Search your library").assertCountEquals(0)
        compose.onAllNodesWithContentDescription("Add books").assertCountEquals(0)
    }

    @Test
    fun `a filter that empties the list keeps the chips and controls`() {
        show(twoStates.copy(filterState = BookFilterState(activeQuickFilters = setOf(BookQuickFilter.FAVORITES))))
        compose.onNodeWithText("No Books Match Your Filters").assertIsDisplayed()
        compose.onNodeWithText("Filtered by Favorites").assertIsDisplayed()
        compose.onNodeWithContentDescription("Sort", substring = true).assertIsDisplayed()
    }

    @Test
    fun `search shows no Library title`() {
        show(twoStates.copy(isSearchActive = true))
        compose.onAllNodesWithText("Library").assertCountEquals(0)
        compose.onAllNodesWithText("Saved").assertCountEquals(0)
    }

    @Test
    fun `the dock's Add is soft only while the Continue line shows`() {
        // Colour is the picture's job; here only that the flag keeps the button.
        show(twoStates)
        compose.onAllNodesWithContentDescription("Add books").onFirst().assertIsDisplayed()
    }

    @Test
    fun `unfolding with the Filters sheet open closes it`() {
        var width by mutableStateOf(WindowWidthClass.Compact)
        state = twoStates
        compose.setContent {
            ParrotTheme {
                CompositionLocalProvider(LocalWindowWidthClass provides width) {
                    BooksListScreenContent(
                        viewState = state,
                        searchFieldState = TextFieldState(),
                        intentDispatcher = IntentDispatcher { intents += it },
                    )
                }
            }
        }
        compose.waitForIdle()
        openFilters()
        compose.onNodeWithText("Apply ·", substring = true).assertExists()
        width = WindowWidthClass.Expanded
        compose.waitForIdle()
        compose.onAllNodesWithText("Apply ·", substring = true).assertCountEquals(0)
    }

    @Test
    fun `unfolding with the Sort sheet open closes it`() {
        var width by mutableStateOf(WindowWidthClass.Compact)
        state = twoStates
        compose.setContent {
            ParrotTheme {
                CompositionLocalProvider(LocalWindowWidthClass provides width) {
                    BooksListScreenContent(viewState = state, searchFieldState = TextFieldState(), intentDispatcher = IntentDispatcher {})
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Sort", substring = true).performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Date added").assertExists()
        width = WindowWidthClass.Expanded
        compose.waitForIdle()
        compose.onAllNodesWithText("Date added").assertCountEquals(0)
    }

    /** The dock's Add drawn with and without the Continue line: the same pixels means the fill did not change. */
    private fun addPixels(width: WindowWidthClass, iosPhone: Boolean = false): Pair<List<Int>, List<Int>> {
        var continueShowing by mutableStateOf(false)
        compose.setContent {
            ParrotTheme {
                CompositionLocalProvider(LocalWindowWidthClass provides width) {
                    BooksListScreenContent(
                        viewState = twoStates,
                        searchFieldState = TextFieldState(),
                        intentDispatcher = IntentDispatcher {},
                        continueShowing = continueShowing,
                        iosPhone = iosPhone,
                    )
                }
            }
        }
        compose.waitForIdle()
        fun pixels(): List<Int> {
            val image = compose.onAllNodesWithContentDescription("Add books").onFirst().captureToImage()
            val map = image.toPixelMap()
            return List(image.width * image.height) { map[it % image.width, it / image.width].toArgb() }
        }
        val plain = pixels()
        continueShowing = true
        compose.waitForIdle()
        return plain to pixels()
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `at Compact Add keeps its accent while the Continue line shows`() {
        val (plain, withContinue) = addPixels(WindowWidthClass.Compact)
        assertEquals(plain, withContinue)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun iphoneAddKeepsItsAccentWhenContinueIsPresent() {
        val (plain, withContinue) = addPixels(WindowWidthClass.Compact, iosPhone = true)
        assertTrue("The primary Add pill changed when Continue appeared", plain == withContinue)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `at Expanded Add keeps its accent fill while the Continue line shows`() {
        val (plain, withContinue) = addPixels(WindowWidthClass.Expanded)
        assertEquals(plain, withContinue)
    }

    @Test
    fun `unfolding with the New shelf sheet open closes it`() {
        var width by mutableStateOf(WindowWidthClass.Compact)
        state = twoStates
        compose.setContent {
            ParrotTheme {
                CompositionLocalProvider(LocalWindowWidthClass provides width) {
                    BooksListScreenContent(viewState = state, searchFieldState = TextFieldState(), intentDispatcher = IntentDispatcher {})
                }
            }
        }
        compose.waitForIdle()
        state = state.copy(viewMode = BookListViewMode.SHELVES)
        compose.waitForIdle()
        compose.onNodeWithText("New shelf").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Make a smart shelf").assertExists()
        width = WindowWidthClass.Expanded
        compose.waitForIdle()
        compose.onAllNodesWithText("Make a smart shelf").assertCountEquals(0)
    }

    @Test
    fun `at Expanded the shelf row's New shelf still opens its sheet`() {
        compose.setContent {
            ParrotTheme {
                CompositionLocalProvider(LocalWindowWidthClass provides WindowWidthClass.Expanded) {
                    BooksListScreenContent(
                        viewState = twoStates.copy(isCompact = false, shelves = listOf(UserShelf(id = "s1", name = "Keep", bookUuids = emptyList()))),
                        searchFieldState = TextFieldState(),
                        intentDispatcher = IntentDispatcher {},
                    )
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("New shelf").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Make a smart shelf").assertExists()
    }

    @Test
    fun `a tag from the sheet while scrolled deep opens at the first book`() = filterChangeOpensAtTheTop { filter, _ -> filter.copy(tag = "cosy") }

    @Test
    fun `a source from the sheet while scrolled deep opens at the first book`() = filterChangeOpensAtTheTop { filter, home -> filter.copy(homeFilter = home) }

    /** Every book keeps matching, so only the scroll can bring the first one back. */
    private fun filterChangeOpensAtTheTop(change: (BookFilterState, BookHome) -> BookFilterState) {
        val books = (0 until 60).map { i -> one.copy(uuid = "b$i", title = "Book ${i.toString().padStart(2, '0')}") }
        val start = BooksListViewState(books = books, isLoading = false, isCompact = true, viewMode = BookListViewMode.GRID, bookTags = books.associate { it.uuid to listOf("cosy") })
        var filter by mutableStateOf(BookFilterState())
        compose.setContent {
            ParrotTheme {
                BooksListScreenContent(viewState = start.copy(filterState = filter), searchFieldState = TextFieldState(), intentDispatcher = IntentDispatcher {})
            }
        }
        compose.waitForIdle()
        compose.onAllNodes(hasScrollToIndexAction()).onFirst().performScrollToIndex(50)
        compose.onNodeWithText("Book 00").assertDoesNotExist()
        filter = change(filter, start.availableHomes.first())
        compose.waitForIdle()
        compose.onNodeWithText("Book 00").assertExists()
    }

    @Test
    fun `a chip change while scrolled deep opens the grid at the first book`() = chipChangeOpensAtTheTop(BookListViewMode.GRID)

    @Test
    fun `a chip change while scrolled deep opens the list at the first book`() = chipChangeOpensAtTheTop(BookListViewMode.LIST)

    private fun chipChangeOpensAtTheTop(mode: BookListViewMode) {
        val books = (0 until 60).map { i -> one.copy(uuid = "b$i", title = "Book ${i.toString().padStart(2, '0')}") }
        val marks = (0 until 30).associate { "b$it" to finished }
        var chip by mutableStateOf<BookReadingState?>(BookReadingState.NotStarted)
        compose.setContent {
            ParrotTheme {
                BooksListScreenContent(
                    viewState = BooksListViewState(books = books, finishMarks = marks, isLoading = false, isCompact = true, viewMode = mode, stateFilter = chip),
                    searchFieldState = TextFieldState(),
                    intentDispatcher = IntentDispatcher {},
                )
            }
        }
        compose.waitForIdle()
        compose.onAllNodes(hasScrollToIndexAction()).onFirst().performScrollToIndex(25)
        compose.onNodeWithText("Book 30").assertDoesNotExist()
        chip = BookReadingState.Finished
        compose.waitForIdle()
        compose.onNodeWithText("Book 00").assertIsDisplayed()
    }
}

package com.retro99.home.ui.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.toMutableStateList
import com.retro99.books.domain.model.BookType
import com.retro99.books.domain.model.links.CopyKey
import com.retro99.books.domain.model.links.CopySource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HomeNavigationStateHolderTest {
    @Test
    fun iosRootBackNeverChangesTabs() {
        val state = state(HomeRootBackPolicy.StayInTab)

        HomeTab.entries.forEach { tab ->
            state.switchTab(tab)

            assertNull(state.backDestination)
            assertFalse(state.goBack())
            assertEquals(tab, state.currentTab)
            assertEquals(listOf(tab.startDestination), state.currentBackStack.toList())
        }
    }

    @Test
    fun androidRootBackReturnsToTheExistingStartTabDestination() {
        val state = state(HomeRootBackPolicy.ReturnToStartTab)
        val detail = HomeDestination.BookDetail("server", "book")
        state.navigateTo(detail)
        state.switchTab(HomeTab.You)

        assertEquals(detail, state.backDestination)
        assertTrue(state.goBack())
        assertEquals(HomeTab.Library, state.currentTab)
        assertEquals(detail, state.currentDestination)
    }

    @Test
    fun startTabRootHasNoBackDestinationOnEitherPlatform() {
        HomeRootBackPolicy.entries.forEach { policy ->
            val state = state(policy)

            assertNull(state.backDestination)
            assertFalse(state.goBack())
        }
    }

    @Test
    fun nestedBackPopsOnlyTheSelectedTabOnEitherPlatform() {
        HomeRootBackPolicy.entries.forEach { policy ->
            val state = state(policy)
            val book = HomeDestination.BookDetail("server", "book")
            state.navigateTo(book)
            state.switchTab(HomeTab.You)
            state.navigateTo(HomeDestination.Diagnostics)

            assertEquals(HomeDestination.You, state.backDestination)
            assertTrue(state.goBack())
            assertEquals(HomeTab.You, state.currentTab)
            assertEquals(HomeDestination.You, state.currentDestination)
            assertEquals(book, state.backStacks.getValue(HomeTab.Library).last())
        }
    }

    @Test
    fun switchingAndReselectingTabsPreservesEveryHistory() {
        val state = state(HomeRootBackPolicy.StayInTab)
        val book = HomeDestination.BookDetail("server", "book")
        val series = HomeDestination.SeriesDetail("series", "Series")
        state.navigateTo(book)
        state.switchTab(HomeTab.Home)
        state.navigateTo(series)
        state.switchTab(HomeTab.Library)
        state.switchTab(HomeTab.Library)

        assertEquals(book, state.currentDestination)
        assertEquals(2, state.currentBackStack.size)
        state.switchTab(HomeTab.Home)
        assertEquals(series, state.currentDestination)
    }

    @Test
    fun theSameDestinationCanBelongToTwoIndependentTabs() {
        val state = state(HomeRootBackPolicy.StayInTab)
        state.navigateTo(HomeDestination.Diagnostics)
        state.switchTab(HomeTab.You)
        state.navigateTo(HomeDestination.Diagnostics)
        state.goBack()

        assertEquals(HomeDestination.You, state.currentDestination)
        assertEquals(HomeDestination.Diagnostics, state.backStacks.getValue(HomeTab.Library).last())
    }

    @Test
    fun replacementUpdatesOnlyItsTargetTabAndPreservesReaderAttribution() {
        val state = state(HomeRootBackPolicy.StayInTab)
        val oldReader = HomeDestination.Reader("server", "old", BookType.EBOOK)
        val reader = HomeDestination.Reader(
            serverId = "server",
            bookUuid = "new",
            bookType = BookType.EBOOK,
            readerOpenEntryPoint = "deep_link",
            readerOpenCorrelationId = "correlation",
        )
        state.navigateTo(oldReader)
        state.switchTab(HomeTab.You)
        state.navigateTo(HomeDestination.Diagnostics)

        state.navigateToReplacing(reader, HomeTab.Library)

        assertEquals(HomeTab.Library, state.currentTab)
        assertEquals(listOf(HomeDestination.BooksList, reader), state.currentBackStack.toList())
        assertEquals(HomeDestination.Diagnostics, state.backStacks.getValue(HomeTab.You).last())
        assertEquals("correlation", (state.currentDestination as HomeDestination.Reader)
            .readerOpenCorrelationId)
    }

    @Test
    fun readFromDetailsOpenedFromTheReaderReturnsToThatReader() {
        val state = state(HomeRootBackPolicy.StayInTab)
        val reader = HomeDestination.Reader("server", "book", BookType.EBOOK)
        state.navigateTo(reader)
        state.navigateTo(HomeDestination.BookDetail("server", "book"))

        state.navigateTo(HomeDestination.Reader("server", "book", BookType.EBOOK))

        assertEquals(listOf(HomeDestination.BooksList, reader), state.currentBackStack.toList())
    }

    @Test
    fun backFromDetailsOpenedFromTheReaderLandsOnTheSameReader() {
        val state = state(HomeRootBackPolicy.StayInTab)
        val reader = HomeDestination.Reader("server", "book", BookType.EBOOK)
        state.navigateTo(reader)
        state.navigateTo(HomeDestination.BookDetail("server", "book"))

        assertTrue(state.goBack())

        assertEquals(reader, state.currentDestination)
        assertEquals(listOf(HomeDestination.BooksList, reader), state.currentBackStack.toList())
    }

    @Test
    fun detailsOpenedFromAReaderStacksOnTopOfItEvenWhenDetailsIsBelow() {
        val state = state(HomeRootBackPolicy.StayInTab)
        val details = HomeDestination.BookDetail("server", "book")
        val reader = HomeDestination.Reader("server", "book", BookType.EBOOK)
        state.navigateTo(details)
        state.navigateTo(reader)

        state.navigateTo(details)
        assertEquals(listOf(HomeDestination.BooksList, details, reader, details), state.currentBackStack.toList())

        state.navigateTo(reader)
        assertEquals(listOf(HomeDestination.BooksList, details, reader), state.currentBackStack.toList())
    }

    @Test
    fun aListenReaderFromDetailsIsStillANewReader() {
        val state = state(HomeRootBackPolicy.StayInTab)
        state.navigateTo(HomeDestination.Reader("server", "book", BookType.EBOOK))
        state.navigateTo(HomeDestination.BookDetail("server", "book"))
        val listen = HomeDestination.Reader("server", "book", BookType.EBOOK, listenMode = true)

        state.navigateTo(listen)

        assertEquals(listen, state.currentDestination)
        assertEquals(4, state.currentBackStack.size)
    }

    @Test
    fun aReaderOfAnotherBookIsNotMistakenForTheOpenOne() {
        val state = state(HomeRootBackPolicy.StayInTab)
        state.navigateTo(HomeDestination.Reader("server", "book", BookType.EBOOK))
        state.navigateTo(HomeDestination.BookDetail("server", "other"))
        val other = HomeDestination.Reader("server", "other", BookType.EBOOK)

        state.navigateTo(other)

        assertEquals(other, state.currentDestination)
        assertEquals(4, state.currentBackStack.size)
    }

    @Test
    fun settingsSignInKeepsItsOriginEvenWhenCloudAccountIsAlreadyOnTheStack() {
        for (page in listOf(HomeDestination.RecapSettings, HomeDestination.CloudPreparedAudio)) {
            val state = state(HomeRootBackPolicy.StayInTab)
            state.switchTab(HomeTab.You)
            state.navigateTo(HomeDestination.SyncAndBackup)
            state.navigateTo(page)
            state.navigateTo(HomeDestination.SyncAndBackup, popToExisting = false)

            assertEquals(page, state.backDestination)
            assertTrue(state.goBack())
            assertEquals(page, state.currentDestination)
        }
    }

    @Test
    fun profileResetRestoresEveryRootAndInvalidatesEvenUnchangedRootState() {
        val state = state(HomeRootBackPolicy.StayInTab)
        state.navigateTo(HomeDestination.Diagnostics)
        state.switchTab(HomeTab.You)
        state.navigateTo(HomeDestination.SyncAndBackup)

        state.resetAllStacks()

        assertEquals(HomeTab.Library, state.currentTab)
        assertEquals(1, state.entryStateGeneration)
        HomeTab.entries.forEach { tab ->
            assertEquals(listOf(tab.startDestination), state.backStacks.getValue(tab).toList())
        }
        state.resetAllStacks()
        assertEquals(2, state.entryStateGeneration)
    }

    @Test
    fun aNonBooksStartTabIsRespectedByTheAndroidPolicy() {
        val state = state(HomeRootBackPolicy.ReturnToStartTab, startTab = HomeTab.Home)
        state.switchTab(HomeTab.You)

        assertEquals(HomeDestination.HomeScreen, state.backDestination)
        assertTrue(state.goBack())
        assertEquals(HomeTab.Home, state.currentTab)
    }

    @Test
    fun replacingTheOpenScreenKeepsWhatIsUnderItAndNeverRemovesATabRoot() {
        val state = state(HomeRootBackPolicy.entries.first())
        val root = state.currentDestination
        val list = HomeDestination.CatalogueBrowse("source")
        state.navigateTo(list)
        state.navigateTo(HomeDestination.CatalogueBrowse("source", "r1"))

        // A catalogue page that turned out to be one book gives way to the book's page.
        val book = HomeDestination.CataloguePublication("source", "r2")
        state.replaceCurrent(book)
        assertEquals(listOf(root, list, book), state.currentBackStack.toList())
        assertTrue(state.goBack())
        assertEquals(list, state.currentDestination)

        assertTrue(state.goBack())
        state.replaceCurrent(book)
        assertEquals(listOf(root, book), state.currentBackStack.toList())
    }

    @Test
    fun openingTheSameSeriesTwiceThenBackLandsOnThePageBeforeIt() {
        val state = state(HomeRootBackPolicy.StayInTab)
        val series = HomeDestination.SeriesDetail("series", "Series")
        state.switchTab(HomeTab.Home)
        state.navigateTo(series)
        state.navigateTo(series)

        assertEquals(listOf(HomeDestination.HomeScreen, series), state.currentBackStack.toList())
        assertTrue(state.goBack())
        assertEquals(HomeDestination.HomeScreen, state.currentDestination)
    }

    @Test
    fun bookThenSeriesThenTheSameBookPopsBackToTheBookOnce() {
        val state = state(HomeRootBackPolicy.StayInTab)
        val book = HomeDestination.BookDetail("server", "book")
        val series = HomeDestination.SeriesDetail("series", "Series")
        state.switchTab(HomeTab.Home)
        state.navigateTo(series)
        state.navigateTo(book)
        state.navigateTo(series)
        state.navigateTo(book)

        assertEquals(listOf(HomeDestination.HomeScreen, series, book), state.currentBackStack.toList())
        assertTrue(state.goBack())
        assertEquals(series, state.currentDestination)
        assertTrue(state.goBack())
        assertEquals(HomeDestination.HomeScreen, state.currentDestination)
    }

    @Test
    fun distinctPagesStillStackInOrder() {
        val state = state(HomeRootBackPolicy.StayInTab)
        val first = HomeDestination.BookDetail("server", "first")
        val second = HomeDestination.BookDetail("server", "second")
        val series = HomeDestination.SeriesDetail("series", "Series")
        state.navigateTo(first)
        state.navigateTo(series)
        state.navigateTo(second)

        assertEquals(listOf(HomeDestination.BooksList, first, series, second), state.currentBackStack.toList())
    }

    @Test
    fun openingTheSamePageInAnotherTabDoesNotTouchTheFirstTab() {
        val state = state(HomeRootBackPolicy.StayInTab)
        val book = HomeDestination.BookDetail("server", "book")
        state.navigateTo(book)
        state.switchTab(HomeTab.Home)
        state.navigateTo(book)

        assertEquals(listOf(HomeDestination.HomeScreen, book), state.currentBackStack.toList())
        assertEquals(listOf(HomeDestination.BooksList, book), state.backStacks.getValue(HomeTab.Library).toList())
    }

    @Test
    fun pushingWithoutPopBackKeepsRepeatsForTheWideWeb() {
        val state = state(HomeRootBackPolicy.ReturnToStartTab)
        val book = HomeDestination.BookDetail("server", "book")
        val series = HomeDestination.SeriesDetail("series", "Series")
        state.navigateTo(book, popToExisting = false)
        state.navigateTo(series, popToExisting = false)
        state.navigateTo(book, popToExisting = false)

        assertEquals(listOf(HomeDestination.BooksList, book, series, book), state.currentBackStack.toList())
    }

    @Test
    fun backOnATabRootIsUnchangedAfterPoppingBackToARepeat() {
        HomeRootBackPolicy.entries.forEach { policy ->
            val state = state(policy)
            val book = HomeDestination.BookDetail("server", "book")
            state.navigateTo(book)
            state.navigateTo(book)

            assertTrue(state.goBack())
            assertEquals(HomeDestination.BooksList, state.currentDestination)
            assertNull(state.backDestination)
            assertFalse(state.goBack())
        }
    }

    @Test
    fun tappingTheCurrentTabOnADeepPageShowsItsTopScreen() {
        val state = state(HomeRootBackPolicy.StayInTab)
        state.navigateTo(HomeDestination.BookDetail("server", "book"))
        state.navigateTo(HomeDestination.SeriesDetail("series", "Series"))

        state.reselectTab()

        assertEquals(HomeTab.Library, state.currentTab)
        assertEquals(listOf(HomeDestination.BooksList), state.currentBackStack.toList())
        assertEquals(0, state.scrollToTopRequest(HomeTab.Library))
    }

    @Test
    fun tappingTheCurrentTabOnItsTopScreenAsksItToScrollToTheTop() {
        val state = state(HomeRootBackPolicy.StayInTab)

        state.reselectTab()
        state.reselectTab()

        assertEquals(listOf(HomeDestination.BooksList), state.currentBackStack.toList())
        assertEquals(2, state.scrollToTopRequest(HomeTab.Library))
        assertEquals(0, state.scrollToTopRequest(HomeTab.Home))
    }

    @Test
    fun switchingToAnotherTabAndBackStillResumesDeep() {
        val state = state(HomeRootBackPolicy.ReturnToStartTab)
        val book = HomeDestination.BookDetail("server", "book")
        state.navigateTo(book)
        state.switchTab(HomeTab.Home)
        state.reselectTab()
        state.switchTab(HomeTab.Library)

        assertEquals(book, state.currentDestination)
        assertEquals(1, state.scrollToTopRequest(HomeTab.Home))
        assertEquals(0, state.scrollToTopRequest(HomeTab.Library))
    }

    @Test
    fun aDeletedBookIsNotShownWhenItsBackgroundTabResumes() {
        val state = state(HomeRootBackPolicy.ReturnToStartTab)
        val book = HomeDestination.BookDetail("local", "gone")
        state.navigateTo(book)
        state.navigateTo(HomeDestination.Positions("local", "gone"))
        state.switchTab(HomeTab.Home)

        state.dropLibraryPagesMissingFrom(emptySet())
        state.switchTab(HomeTab.Library)

        assertEquals(listOf(HomeDestination.BooksList), state.currentBackStack.toList())
    }

    @Test
    fun droppingADeletedBookKeepsOtherPagesAndThePageOnScreen() {
        val state = state(HomeRootBackPolicy.StayInTab)
        val kept = HomeDestination.BookDetail("local", "kept")
        val series = HomeDestination.SeriesDetail("series", "Series")
        state.navigateTo(HomeDestination.BookDetail("local", "gone"))
        state.navigateTo(kept)
        state.switchTab(HomeTab.Home)
        state.navigateTo(series)
        state.navigateTo(HomeDestination.BookDetail("local", "gone"))

        state.dropLibraryPagesMissingFrom(setOf("kept"))

        // The page on screen leaves by itself (book details does after Delete).
        assertEquals(
            listOf(HomeDestination.HomeScreen, series, HomeDestination.BookDetail("local", "gone")),
            state.currentBackStack.toList(),
        )
        assertEquals(listOf(HomeDestination.BooksList, kept), state.backStacks.getValue(HomeTab.Library).toList())
    }

    @Test
    fun aRestoredReaderOfADeletedBookLeavesOnTheFirstIds() {
        val state = state(HomeRootBackPolicy.StayInTab)
        state.navigateTo(HomeDestination.Reader("local", "gone", BookType.EBOOK))

        state.dropLibraryPagesMissingFrom(emptySet(), includeVisible = true)

        assertEquals(listOf(HomeDestination.BooksList), state.currentBackStack.toList())
    }

    @Test
    fun aLoneRestoredReaderOfADeletedBookLeavesOnTheFirstIdsAndTheTabRootComesBack() {
        val lone = HomeTab.entries.associateWith { tab -> listOf<HomeDestination>(tab.startDestination).toMutableStateList() }
        lone.getValue(HomeTab.DEFAULT).apply {
            clear()
            add(HomeDestination.Reader("local", "gone", BookType.EBOOK))
        }
        val state = HomeNavigationStateHolder(
            startTab = HomeTab.DEFAULT,
            currentTabState = mutableStateOf(HomeTab.DEFAULT),
            backStacks = lone,
            rootBackPolicy = HomeRootBackPolicy.StayInTab,
        )

        state.dropLibraryPagesMissingFrom(emptySet(), includeVisible = true)

        assertEquals(listOf(HomeTab.DEFAULT.startDestination), state.currentBackStack.toList())
    }

    @Test
    fun aBookWithTheSameIdOnAnotherServerIsKept() {
        val state = state(HomeRootBackPolicy.StayInTab)
        val other = HomeDestination.BookDetail("server", "gone")
        state.navigateTo(other)
        state.switchTab(HomeTab.You)

        state.dropLibraryPagesMissingFrom(emptySet())

        assertEquals(listOf(HomeDestination.BooksList, other), state.backStacks.getValue(HomeTab.Library).toList())
    }

    @Test
    fun openingTheSameBooksReaderAgainAddsItAndKeepsThePagesBetween() {
        val state = state(HomeRootBackPolicy.ReturnToStartTab)
        val reader = HomeDestination.Reader("local", "book", BookType.EBOOK)
        val positions = HomeDestination.Positions("local", "book")
        state.navigateTo(reader)
        state.navigateTo(positions)
        state.navigateTo(reader)

        assertEquals(listOf(HomeDestination.BooksList, reader, positions, reader), state.currentBackStack.toList())
    }

    @Test
    fun aDeletedBooksNotesAreNotResumedEither() {
        val state = state(HomeRootBackPolicy.ReturnToStartTab)
        state.navigateTo(HomeDestination.BookDetail("local", "gone"))
        state.navigateTo(HomeDestination.NotesHighlights(CopyKey(CopySource.Library, "gone").value))
        state.switchTab(HomeTab.Home)

        state.dropLibraryPagesMissingFrom(emptySet())
        state.switchTab(HomeTab.Library)

        assertEquals(listOf(HomeDestination.BooksList), state.currentBackStack.toList())
    }

    @Test
    fun aWebFrameKeepsRepeatsStackedAtEveryWidth() {
        // The narrow web shows the bottom bar itself (showsTabs false), but browser history still walks every page.
        assertFalse(popsBackToRepeats(NarrowWebFrame))
        assertTrue(popsBackToRepeats(null))
    }

    @Test
    fun aRestoredPageOfABookDeletedMeanwhileIsDroppedOnTheFirstIds() {
        // Restored after process death: "gone" was deleted while nothing observed the library.
        val state = state(HomeRootBackPolicy.ReturnToStartTab)
        val kept = HomeDestination.BookDetail("local", "kept")
        state.navigateTo(HomeDestination.BookDetail("local", "gone"))
        state.navigateTo(kept)
        state.navigateTo(HomeDestination.Positions("local", "kept"))

        state.dropLibraryPagesMissingFrom(setOf("kept"))

        assertEquals(
            listOf(HomeDestination.BooksList, kept, HomeDestination.Positions("local", "kept")),
            state.currentBackStack.toList(),
        )
    }

    @Test
    fun theWebLeavesEveryTabsStackWhenALibraryBookIsDeleted() {
        val state = state(HomeRootBackPolicy.ReturnToStartTab)
        state.navigateTo(HomeDestination.BookDetail("local", "gone"))
        state.navigateTo(HomeDestination.SeriesDetail("series:s", "S"))
        state.switchTab(HomeTab.Home)
        state.navigateTo(HomeDestination.BookDetail("local", "gone"))
        state.navigateTo(HomeDestination.SeriesDetail("series:t", "T"))
        state.switchTab(HomeTab.Library)
        val before = state.backStacks.mapValues { it.value.toList() }

        if (dropsDeletedBooksPages(NarrowWebFrame)) state.dropLibraryPagesMissingFrom(emptySet())

        assertEquals(before, state.backStacks.mapValues { it.value.toList() })
        assertTrue(dropsDeletedBooksPages(null))
    }

    @Test
    fun aNewCatalogueLinkAfterARestoreAddsAPageThoughItsReferenceRepeats() {
        // After process death the reference counter starts at r1 again, so a new place can carry a restored page's reference.
        val first = HomeDestination.CatalogueBrowse("src", "r1")
        val second = HomeDestination.CatalogueBrowse("src", "r2")
        val book = HomeDestination.CataloguePublication("src", "r3")
        val state = HomeNavigationStateHolder(
            startTab = HomeTab.You,
            currentTabState = mutableStateOf(HomeTab.You),
            backStacks = HomeTab.entries.associateWith { tab ->
                (if (tab == HomeTab.You) listOf(tab.startDestination, HomeDestination.CatalogueSources, first, second, book) else listOf(tab.startDestination)).toMutableStateList()
            },
        )

        state.navigateTo(HomeDestination.CatalogueBrowse("src", "r1"))
        state.navigateTo(HomeDestination.CataloguePublication("src", "r3"))

        assertEquals(
            listOf(HomeTab.You.startDestination, HomeDestination.CatalogueSources, first, second, book, first, book),
            state.currentBackStack.toList(),
        )
    }

    @Test
    fun aWebTabTapLeavesTheDeepPageForTheBrowsersHistory() {
        assertFalse(reselectPopsToRoot(NarrowWebFrame))
        assertTrue(reselectPopsToRoot(null))
    }

    @Test
    fun aBooksSeriesLinkIsTheSeriesTabsOwnPage() {
        val state = state(HomeRootBackPolicy.ReturnToStartTab, startTab = HomeTab.Home)
        // The Series tab's row: its key is the series' normalised name (buildSeriesBrowse).
        val row = HomeDestination.SeriesDetail("series:nav web series", "Nav Web Series")
        state.navigateTo(row)
        state.navigateTo(HomeDestination.BookDetail("local", "book"))

        state.navigateTo(seriesPageFromBook(null, "book-series-uuid", "Nav Web Series "))

        assertEquals(listOf(HomeDestination.HomeScreen, row), state.currentBackStack.toList())
    }

    @Test
    fun onTheWebABooksSeriesLinkKeepsItsOwnPageAsOnMain() {
        // The web never pops back, while shell.js steps history back to an address it came from, so
        // one address for both routes would put the stack and browser history out of step.
        assertEquals(
            HomeDestination.SeriesDetail("book-series-uuid", "Nav Web Series "),
            seriesPageFromBook(NarrowWebFrame, "book-series-uuid", "Nav Web Series "),
        )
    }

    private object NarrowWebFrame : HomeFrame {
        @Composable override fun showsTabs() = false
        @Composable override fun Frame(state: HomeFrameState, body: @Composable () -> Unit) = body()
        @Composable override fun librarySearch(temporary: Boolean): String? = null
        override fun onLibrarySearchChanged(text: String, temporary: Boolean) = Unit
        override val addBooksRequest: Long? = null
        override fun onAddBooksRequestConsumed(id: Long) = Unit
        @Composable override fun BookPageActions(serverId: String, bookUuid: String) = Unit
    }

    @Test
    fun seriesIsAViewOfTheLibraryOnePageAboveItsShelf() {
        val state = state(HomeRootBackPolicy.ReturnToStartTab)
        state.switchTab(HomeTab.You)
        state.openSeriesList()

        assertEquals(HomeTab.Library, state.currentTab)
        assertEquals(listOf(HomeDestination.BooksList, HomeDestination.SeriesList), state.currentBackStack.toList())
        assertTrue(state.goBack())
        assertEquals(HomeDestination.BooksList, state.currentDestination)
        assertEquals(HomeTab.Library, state.currentTab)
    }

    @Test
    fun openingTheSeriesListTwiceStillLeavesOneBackStep() {
        val state = state(HomeRootBackPolicy.ReturnToStartTab)
        state.openSeriesList()
        state.openSeriesList()

        assertEquals(listOf(HomeDestination.BooksList, HomeDestination.SeriesList), state.currentBackStack.toList())
    }

    @Test
    fun statisticsAndSettingsOpenInsideYouAndBackComesBackToIt() {
        val state = state(HomeRootBackPolicy.ReturnToStartTab)
        state.switchTab(HomeTab.You)
        state.navigateTo(HomeDestination.Statistics)
        assertEquals(listOf(HomeDestination.You, HomeDestination.Statistics), state.currentBackStack.toList())
        assertTrue(state.goBack())
        assertEquals(HomeDestination.You, state.currentDestination)

        state.navigateTo(HomeDestination.AppSettings)
        state.navigateTo(HomeDestination.ServerManagement)
        assertTrue(state.goBack())
        assertEquals(HomeDestination.AppSettings, state.currentDestination)
        assertTrue(state.goBack())
        assertEquals(HomeDestination.You, state.currentDestination)
        // The tab's root: Back leaves for the start tab, as from any tab.
        assertTrue(state.goBack())
        assertEquals(HomeTab.DEFAULT, state.currentTab)
    }

    @Test
    fun aLinkToAPageOfYouOpensYouWithBackToItsRoot() {
        val state = state(HomeRootBackPolicy.ReturnToStartTab)
        val target = HomeDestination.ServerManagement
        state.switchTab(target.linkTab(state.currentTab))
        state.navigateTo(target, popToExisting = false)

        assertEquals(HomeTab.You, state.currentTab)
        assertEquals(listOf(HomeDestination.You, target), state.currentBackStack.toList())
    }

    @Test
    fun aBookFromALinkSitsOverTheLibraryShelf() {
        val state = state(HomeRootBackPolicy.ReturnToStartTab)
        state.switchTab(HomeTab.You)
        val reader = HomeDestination.Reader("local", "b", BookType.EBOOK)
        state.navigateToReplacing(reader, HomeTab.READER_LINK)

        assertEquals(HomeTab.Library, state.currentTab)
        assertEquals(listOf(HomeDestination.BooksList, reader), state.currentBackStack.toList())
        assertTrue(state.goBack())
        assertEquals(HomeDestination.BooksList, state.currentDestination)
    }

    @Test
    fun aBookOpenedFromTheAddBooksPageTakesThePagesPlaceSoBackGoesToTheLibrary() {
        listOf(true, false).forEach { popToExisting ->
            val state = state(HomeRootBackPolicy.ReturnToStartTab)
            state.navigateTo(HomeDestination.AddBooks, popToExisting)
            val reader = HomeDestination.Reader("local", "b", BookType.EBOOK)
            state.navigateTo(reader, popToExisting)

            assertEquals(listOf(HomeDestination.BooksList, reader), state.currentBackStack.toList())
            assertTrue(state.goBack())
            assertEquals(HomeDestination.BooksList, state.currentDestination)
        }
    }

    @Test
    fun showingACatalogueBookPushesAShelfVisitAndBackReturnsToThePublication() {
        for (tab in listOf(HomeTab.Library, HomeTab.You)) {
            val state = state(HomeRootBackPolicy.ReturnToStartTab)
            state.switchTab(tab)
            val earlierDetails = HomeDestination.BookDetail("local", "saved-id")
            state.navigateTo(earlierDetails)
            state.navigateTo(HomeDestination.AddBooks)
            state.navigateTo(HomeDestination.CatalogueBrowse("wiki"))
            val publication = HomeDestination.CataloguePublication("wiki", "entry")
            state.navigateTo(publication)
            val catalogueStack = state.currentBackStack.toList()
            assertEquals(null, state.selectedNavigationTab)
            assertTrue(state.visitLibraryFromCatalogue())
            assertEquals(HomeTab.Library, state.selectedNavigationTab)
            assertEquals(tab, state.currentTab)
            assertEquals(catalogueStack, state.currentBackStack.dropLast(1))
            assertEquals(HomeDestination.LibraryVisit(), state.currentDestination)
            val allBooks = HomeDestination.LibraryVisit("saved-id")
            state.navigateTo(allBooks)
            state.navigateTo(earlierDetails)
            assertTrue(state.goBack())
            assertEquals(allBooks, state.currentDestination)
            assertTrue(state.goBack())
            assertEquals(HomeDestination.LibraryVisit(), state.currentDestination)
            assertTrue(state.goBack())
            assertEquals(publication, state.currentDestination)
            assertTrue(state.goBack())
            assertEquals(HomeDestination.CatalogueBrowse("wiki"), state.currentDestination)
        }
    }

    @Test
    fun otherPagesOpenedFromTheAddBooksPageStillSitOverIt() {
        val state = state(HomeRootBackPolicy.ReturnToStartTab)
        state.navigateTo(HomeDestination.AddBooks)
        state.navigateTo(HomeDestination.CatalogueSources)

        assertEquals(
            listOf(HomeDestination.BooksList, HomeDestination.AddBooks, HomeDestination.CatalogueSources),
            state.currentBackStack.toList(),
        )
    }

    @Test
    fun aCatalogueAddedInTheConnectFlowOpensAndBackGoesToWhereTheFlowStarted() {
        val state = state(HomeRootBackPolicy.ReturnToStartTab)
        state.navigateTo(HomeDestination.AddBooks)
        state.navigateTo(HomeDestination.ConnectSource)
        state.navigateTo(HomeDestination.AddCatalogue())

        state.finishAddFlow(HomeDestination.CatalogueBrowse("c1"))

        assertEquals(listOf(HomeDestination.BooksList, HomeDestination.AddBooks, HomeDestination.CatalogueBrowse("c1")), state.currentBackStack.toList())
        assertTrue(state.goBack())
        assertEquals(HomeDestination.AddBooks, state.currentDestination)
    }

    @Test
    fun finishingTheConnectFlowWithNothingToOpenReturnsToWhereItStartedAndLeavesOtherPagesAlone() {
        val state = state(HomeRootBackPolicy.ReturnToStartTab)
        state.navigateTo(HomeDestination.AddBooks)
        state.navigateTo(HomeDestination.ConnectSource)
        state.navigateTo(HomeDestination.AddCatalogue(webdav = true))
        state.finishAddFlow(null)
        assertEquals(listOf(HomeDestination.BooksList, HomeDestination.AddBooks), state.currentBackStack.toList())

        state.finishAddFlow(null)
        assertEquals(listOf(HomeDestination.BooksList, HomeDestination.AddBooks), state.currentBackStack.toList())
    }

    @Test
    fun removingACatalogueDropsItsPagesAndShowsAddBooks() {
        val state = state(HomeRootBackPolicy.ReturnToStartTab)
        state.navigateTo(HomeDestination.AddBooks)
        state.navigateTo(HomeDestination.CatalogueBrowse("c1"))
        state.navigateTo(HomeDestination.CatalogueSettings("c1"))

        state.showAddBooksAfterRemoval()

        assertEquals(listOf(HomeDestination.BooksList, HomeDestination.AddBooks), state.currentBackStack.toList())
    }

    @Test
    fun removingACatalogueOpenedFromOutsideAddBooksPutsAddBooksOverTheLibrary() {
        val state = state(HomeRootBackPolicy.ReturnToStartTab)
        state.navigateTo(HomeDestination.CatalogueSources)
        state.navigateTo(HomeDestination.CatalogueSettings("c1"))

        state.showAddBooksAfterRemoval()

        assertEquals(listOf(HomeDestination.BooksList, HomeDestination.AddBooks), state.currentBackStack.toList())
        assertTrue(state.goBack())
        assertEquals(HomeDestination.BooksList, state.currentDestination)
    }

    @Test
    fun backFromAFreeBooksPresetPageReturnsToTheFreeBooksList() {
        val state = state(HomeRootBackPolicy.ReturnToStartTab)
        state.navigateTo(HomeDestination.AddBooks)
        state.navigateTo(HomeDestination.CatalogueSources)
        state.navigateTo(HomeDestination.FreeBooksPreset("gutenberg"))

        assertEquals(HomeDestination.CatalogueSources, state.backDestination)
        assertTrue(state.goBack())
        assertEquals(HomeDestination.CatalogueSources, state.currentDestination)
    }

    @Test
    fun aPresetAddedFromItsPageIsOpenedInItsPlaceSoBackReturnsToTheList() {
        val state = state(HomeRootBackPolicy.ReturnToStartTab)
        state.navigateTo(HomeDestination.CatalogueSources)
        state.navigateTo(HomeDestination.FreeBooksPreset("gutenberg"))

        state.replaceCurrent(HomeDestination.CatalogueBrowse("cat-1"))

        assertTrue(state.goBack())
        assertEquals(HomeDestination.CatalogueSources, state.currentDestination)
    }

    @Test
    fun anyReaderOpenedOverTheAddBooksPageTakesItsPlace() {
        // Deep link, Continue bubble and widget all arrive as a Reader: Back from it is the Library.
        listOf(BookType.EBOOK, BookType.AUDIOBOOK, BookType.READALOUD).forEach { type ->
            val state = state(HomeRootBackPolicy.ReturnToStartTab)
            state.navigateTo(HomeDestination.AddBooks)
            val reader = HomeDestination.Reader("cloud", "x", type)
            state.navigateTo(reader)

            assertEquals(listOf(HomeDestination.BooksList, reader), state.currentBackStack.toList())
        }
    }

    @Test
    fun aReaderOpenedFromAPageOverTheAddBooksPageStacksOverThatPage() {
        val state = state(HomeRootBackPolicy.ReturnToStartTab)
        val detail = HomeDestination.BookDetail("local", "b")
        val reader = HomeDestination.Reader("local", "b", BookType.EBOOK)
        state.navigateTo(HomeDestination.AddBooks)
        state.navigateTo(detail)
        state.navigateTo(reader)

        assertEquals(listOf(HomeDestination.BooksList, HomeDestination.AddBooks, detail, reader), state.currentBackStack.toList())
    }

    @Test
    fun serverManagementStaysOpenableFromTheAddBooksPage() {
        val state = state(HomeRootBackPolicy.ReturnToStartTab)
        state.navigateTo(HomeDestination.AddBooks)
        val row = com.retro99.settings.ui.sources.AddSourceRow("k:s", "Name", "s", null, com.retro99.settings.ui.sources.AddSourceTarget.ServerDetail)
        state.navigateTo(addSourceDestination(row))

        assertEquals(
            listOf(HomeDestination.BooksList, HomeDestination.AddBooks, HomeDestination.ServerManagement),
            state.currentBackStack.toList(),
        )
        assertTrue(state.goBack())
        assertEquals(HomeDestination.AddBooks, state.currentDestination)
    }

    private fun state(
        policy: HomeRootBackPolicy,
        startTab: HomeTab = HomeTab.DEFAULT,
    ) = HomeNavigationStateHolder(
        startTab = startTab,
        currentTabState = mutableStateOf(startTab),
        backStacks = HomeTab.entries.associateWith { tab ->
            listOf(tab.startDestination).toMutableStateList()
        },
        rootBackPolicy = policy,
    )
}

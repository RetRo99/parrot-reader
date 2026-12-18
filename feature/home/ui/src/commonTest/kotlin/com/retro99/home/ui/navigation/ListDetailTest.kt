package com.retro99.home.ui.navigation

import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.toMutableStateList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ListDetailTest {
    private val book = HomeDestination.BookDetail("server", "book")

    @Test
    fun `a Library book opens beside the list on a wide window`() {
        assertEquals(SidePanel(HomeDestination.BooksList, book), ListDetail.panel(listOf(HomeDestination.BooksList, book), twoPane = true))
    }

    @Test
    fun `a Library series opens beside the list`() {
        val series = HomeDestination.SeriesDetail("s", "Series")
        assertEquals(SidePanel(HomeDestination.BooksList, series), ListDetail.panel(listOf(HomeDestination.BooksList, series), twoPane = true))
    }

    @Test
    fun `one pane keeps every page full screen`() {
        assertNull(ListDetail.panel(listOf(HomeDestination.BooksList, book), twoPane = false))
        assertNull(ListDetail.panel(listOf(HomeDestination.You, HomeDestination.Statistics), twoPane = false))
    }

    @Test
    fun `a list alone has no panel`() {
        assertNull(ListDetail.panel(listOf(HomeDestination.BooksList), twoPane = true))
        assertNull(ListDetail.panel(emptyList(), twoPane = true))
    }

    @Test
    fun `the reader and edit pages stay full screen`() {
        val edit = HomeDestination.EditDetails("server", "book")
        assertNull(ListDetail.panel(listOf(HomeDestination.BooksList, book, edit), twoPane = true))
        val reader = HomeDestination.Reader("server", "book", com.retro99.books.domain.model.BookType.EBOOK)
        assertNull(ListDetail.panel(listOf(HomeDestination.BooksList, reader), twoPane = true))
    }

    @Test
    fun `a page opened from the panel replaces what the pane shows`() {
        val series = HomeDestination.SeriesDetail("s", "Series")
        assertEquals(SidePanel(HomeDestination.BooksList, series), ListDetail.panel(listOf(HomeDestination.BooksList, book, series), twoPane = true))
    }

    @Test
    fun `You opens Statistics and every settings page beside its list`() {
        listOf(
            HomeDestination.Statistics, HomeDestination.AppSettings, HomeDestination.ServerManagement,
            HomeDestination.SyncAndBackup, HomeDestination.Diagnostics, HomeDestination.Readwise,
            HomeDestination.Hardcover, HomeDestination.KosyncSync,
        ).forEach { page ->
            assertEquals(SidePanel(HomeDestination.You, page), ListDetail.panel(listOf(HomeDestination.You, page), twoPane = true), "$page")
        }
    }

    @Test
    fun `the open book is the selected row of the Library list`() {
        assertEquals("book", ListDetail.selection(book))
    }

    @Test
    fun `each You page selects the You row that opens it`() {
        assertEquals(ListDetail.YOU_ACCOUNT, ListDetail.selection(HomeDestination.SyncAndBackup))
        assertEquals(ListDetail.YOU_SOURCES, ListDetail.selection(HomeDestination.ServerManagement))
        assertEquals(ListDetail.YOU_STATISTICS, ListDetail.selection(HomeDestination.Statistics))
        listOf(HomeDestination.AppSettings, HomeDestination.Diagnostics, HomeDestination.Readwise, HomeDestination.KosyncSync)
            .forEach { assertEquals(ListDetail.YOU_SETTINGS, ListDetail.selection(it), "$it") }
    }

    @Test
    fun `no page or a page with no row selects nothing`() {
        assertNull(ListDetail.selection(null))
        assertNull(ListDetail.selection(HomeDestination.SeriesDetail("s", "Series")))
        assertNull(ListDetail.selection(HomeDestination.BooksList))
    }

    @Test
    fun `wide web with a mouse keeps its own Settings two panes`() {
        assertNull(ListDetail.panel(listOf(HomeDestination.You, HomeDestination.AppSettings), twoPane = true, webPointer = true))
        assertEquals(
            SidePanel(HomeDestination.You, HomeDestination.Statistics),
            ListDetail.panel(listOf(HomeDestination.You, HomeDestination.Statistics), twoPane = true, webPointer = true),
        )
    }

    @Test
    fun `a page that is not a detail of its root stays full screen`() {
        assertNull(ListDetail.panel(listOf(HomeDestination.NotesHighlights(), book), twoPane = true))
        assertNull(ListDetail.panel(listOf(HomeDestination.HomeScreen, book), twoPane = true))
        assertNull(ListDetail.panel(listOf(HomeDestination.BooksList, HomeDestination.Statistics), twoPane = true))
    }

    @Test
    fun `Back closes the side panel first and then the app leaves the tab`() {
        val state = HomeNavigationStateHolder(
            startTab = HomeTab.Library,
            currentTabState = mutableStateOf(HomeTab.Library),
            backStacks = HomeTab.entries.associateWith { listOf(it.startDestination).toMutableStateList() },
            rootBackPolicy = HomeRootBackPolicy.ReturnToStartTab,
        )
        state.navigateTo(book)
        assertTrue(ListDetail.panel(state.currentBackStack.toList(), twoPane = true) != null)
        assertTrue(state.goBack())
        assertEquals(HomeTab.Library, state.currentTab)
        assertEquals(HomeDestination.BooksList, state.currentDestination)
        assertNull(ListDetail.panel(state.currentBackStack.toList(), twoPane = true))
        assertFalse(state.goBack())
    }

    @Test
    fun `Back steps one panel at a time inside You`() {
        val state = HomeNavigationStateHolder(
            startTab = HomeTab.You,
            currentTabState = mutableStateOf(HomeTab.You),
            backStacks = HomeTab.entries.associateWith { listOf(it.startDestination).toMutableStateList() },
            rootBackPolicy = HomeRootBackPolicy.ReturnToStartTab,
        )
        state.navigateTo(HomeDestination.AppSettings)
        state.navigateTo(HomeDestination.ServerManagement)
        assertEquals(HomeDestination.ServerManagement, ListDetail.panel(state.currentBackStack.toList(), twoPane = true)?.page)
        assertTrue(state.goBack())
        assertEquals(HomeDestination.AppSettings, ListDetail.panel(state.currentBackStack.toList(), twoPane = true)?.page)
        assertTrue(state.goBack())
        assertNull(ListDetail.panel(state.currentBackStack.toList(), twoPane = true))
        assertEquals(HomeDestination.You, state.currentDestination)
    }

    private fun stateFor(tab: HomeTab) = HomeNavigationStateHolder(
        startTab = tab,
        currentTabState = mutableStateOf(tab),
        backStacks = HomeTab.entries.associateWith { listOf(it.startDestination).toMutableStateList() },
        rootBackPolicy = HomeRootBackPolicy.ReturnToStartTab,
    )

    @Test
    fun `choosing another row in the list replaces the open page and one Back closes the panel`() {
        val state = stateFor(HomeTab.Library)
        val other = HomeDestination.BookDetail("server", "other")
        state.navigateTo(book)
        state.navigateTo(other, selectInPlace = true)
        assertEquals(listOf(HomeDestination.BooksList, other), state.currentBackStack.toList())
        assertTrue(state.goBack())
        assertEquals(listOf(HomeDestination.BooksList), state.currentBackStack.toList())
    }

    @Test
    fun `choosing a row replaces a page that was itself opened from the panel`() {
        val state = stateFor(HomeTab.Library)
        val series = HomeDestination.SeriesDetail("s", "Series")
        val other = HomeDestination.BookDetail("server", "other")
        state.navigateTo(book)
        state.navigateTo(series)
        state.navigateTo(other, selectInPlace = true)
        assertEquals(listOf(HomeDestination.BooksList, other), state.currentBackStack.toList())
    }

    @Test
    fun `a page opened from inside the panel still adds to the stack`() {
        val state = stateFor(HomeTab.Library)
        val series = HomeDestination.SeriesDetail("s", "Series")
        state.navigateTo(book)
        state.navigateTo(series)
        assertEquals(listOf(HomeDestination.BooksList, book, series), state.currentBackStack.toList())
    }

    @Test
    fun `choosing a row with no panel open just opens it`() {
        val state = stateFor(HomeTab.Library)
        state.navigateTo(book, selectInPlace = true)
        assertEquals(listOf(HomeDestination.BooksList, book), state.currentBackStack.toList())
    }

    @Test
    fun `choosing a page that stays full screen adds it on top of the panel`() {
        val state = stateFor(HomeTab.Library)
        val edit = HomeDestination.EditDetails("server", "book")
        state.navigateTo(book)
        state.navigateTo(edit, selectInPlace = true)
        assertEquals(listOf(HomeDestination.BooksList, book, edit), state.currentBackStack.toList())
    }

    @Test
    fun `choosing another settings row in You replaces the open page`() {
        val state = stateFor(HomeTab.You)
        state.navigateTo(HomeDestination.AppSettings)
        state.navigateTo(HomeDestination.Statistics, selectInPlace = true)
        assertEquals(listOf(HomeDestination.You, HomeDestination.Statistics), state.currentBackStack.toList())
        assertTrue(state.goBack())
        assertEquals(HomeDestination.You, state.currentDestination)
    }

    @Test
    fun `a book opened with no list pane choice stacks over the open book and Back walks through both`() {
        val state = stateFor(HomeTab.Library)
        val other = HomeDestination.BookDetail("server", "other")
        state.navigateTo(book)
        state.navigateTo(other)
        assertEquals(listOf(HomeDestination.BooksList, book, other), state.currentBackStack.toList())
        assertEquals(other, ListDetail.panel(state.currentBackStack.toList(), twoPane = true)?.page)
        assertTrue(state.goBack())
        assertEquals(book, ListDetail.panel(state.currentBackStack.toList(), twoPane = true)?.page)
    }

    @Test
    fun `a book opened from outside the list pane replaces the open page when it asks to`() {
        val state = stateFor(HomeTab.Library)
        val other = HomeDestination.BookDetail("server", "other")
        state.navigateTo(book)
        state.navigateTo(other, selectInPlace = true)
        assertEquals(listOf(HomeDestination.BooksList, other), state.currentBackStack.toList())
        assertTrue(state.goBack())
        assertEquals(HomeDestination.BooksList, state.currentDestination)
    }

    @Test
    fun `wide web with a mouse shows a You page beside the list only when it is not a settings page`() {
        // Picking a You row can only happen while the You list is on screen: a settings page hides it on web.
        val onList = listOf(HomeDestination.You, HomeDestination.Statistics)
        assertEquals(SidePanel(HomeDestination.You, HomeDestination.Statistics), ListDetail.panel(onList, twoPane = true, webPointer = true))
        val state = stateFor(HomeTab.You)
        state.navigateTo(HomeDestination.Statistics)
        state.navigateTo(HomeDestination.AppSettings, selectInPlace = true)
        assertEquals(listOf(HomeDestination.You, HomeDestination.AppSettings), state.currentBackStack.toList())
        assertNull(ListDetail.panel(state.currentBackStack.toList(), twoPane = true, webPointer = true))
        assertTrue(state.goBack())
        assertEquals(HomeDestination.You, state.currentDestination)
    }
}

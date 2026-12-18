package com.retro99.home.ui.navigation

import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.toMutableStateList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Notes & highlights as the Saved tab. */
class HomeNotesTabTest {
    private val root = HomeDestination.NotesHighlights()
    private val book = HomeDestination.BookDetail("local", "b")
    private val bookNotes = HomeDestination.NotesHighlights("library:b")

    private fun state(policy: HomeRootBackPolicy = HomeRootBackPolicy.ReturnToStartTab) = HomeNavigationStateHolder(
        startTab = HomeTab.Library,
        currentTabState = mutableStateOf(HomeTab.Library),
        backStacks = HomeTab.entries.associateWith { listOf(it.startDestination).toMutableStateList() },
        rootBackPolicy = policy,
    )

    @Test
    fun savedSitsBetweenLibraryAndYou() {
        assertEquals(
            listOf(HomeTab.Library, HomeTab.Saved, HomeTab.You),
            HomeTab.entries.filter { it != HomeTab.Home },
        )
    }

    @Test
    fun theTabOpensTheWholeList() {
        assertEquals(root, HomeTab.Saved.startDestination)
    }

    @Test
    fun switchingToNotesShowsItsRoot() {
        val state = state()
        state.switchTab(HomeTab.Saved)
        assertEquals(root, state.currentDestination)
    }

    @Test
    fun backOnTheNotesRootGoesWhereAnyTabRootGoes() {
        val state = state()
        state.switchTab(HomeTab.Saved)
        assertEquals(HomeDestination.BooksList, state.backDestination)
        assertTrue(state.goBack())
        assertEquals(HomeTab.Library, state.currentTab)

        val stays = state(HomeRootBackPolicy.StayInTab)
        stays.switchTab(HomeTab.Saved)
        assertNull(stays.backDestination)
        assertFalse(stays.goBack())
        assertEquals(HomeTab.Saved, stays.currentTab)
    }

    @Test
    fun aBooksNotesStayPushedOnTheBooksTab() {
        val state = state()
        state.navigateTo(book)
        state.navigateTo(bookNotes)
        assertEquals(HomeTab.Library, state.currentTab)
        assertEquals(listOf(HomeDestination.BooksList, book, bookNotes), state.currentBackStack.toList())
        assertEquals(listOf<HomeDestination>(root), state.backStacks.getValue(HomeTab.Saved).toList())
    }

    @Test
    fun aBookOpenedFromTheTabStaysOnTheTab() {
        val state = state()
        state.switchTab(HomeTab.Saved)
        state.navigateTo(book)
        assertEquals(HomeTab.Saved, state.currentTab)
        state.goBack()
        assertEquals(root, state.currentDestination)
    }

    @Test
    fun theTabKeepsItsPageAcrossTabs() {
        val state = state()
        state.switchTab(HomeTab.Saved)
        state.navigateTo(book)
        state.switchTab(HomeTab.Library)
        state.switchTab(HomeTab.Saved)
        assertEquals(book, state.currentDestination)
    }

    @Test
    fun aProfileChangeResetsTheTab() {
        val state = state()
        state.switchTab(HomeTab.Saved)
        state.navigateTo(book)
        state.resetAllStacks()
        assertEquals(listOf<HomeDestination>(root), state.backStacks.getValue(HomeTab.Saved).toList())
    }

    @Test
    fun onlyTheTabRootHasNoBackArrow() {
        assertFalse(notesPageShowsBack(HomeTab.Saved, root))
        assertTrue(notesPageShowsBack(HomeTab.Saved, bookNotes))
        assertTrue(notesPageShowsBack(HomeTab.Library, bookNotes))
        // A stack restored from before the tab.
        assertTrue(notesPageShowsBack(HomeTab.Library, root))
    }
}

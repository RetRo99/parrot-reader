package com.retro99.home.ui.navigation

import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.toMutableStateList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** QA-BUG-0816: an Add books notice survives a child page and is gone after Back to the Library. */
class AddBooksNoticeTest {
    private fun state() = HomeNavigationStateHolder(
        startTab = HomeTab.DEFAULT,
        currentTabState = mutableStateOf(HomeTab.DEFAULT),
        backStacks = HomeTab.entries.associateWith { listOf(it.startDestination).toMutableStateList() },
        rootBackPolicy = HomeRootBackPolicy.ReturnToStartTab,
    )

    private fun noticeBelongsToVisit(state: HomeNavigationStateHolder): () -> Boolean {
        val visit = assertNotNull(state.activeAddBooksVisit)
        return { state.activeAddBooksVisit == visit }
    }

    @Test
    fun openingAddBooksFromACatalogueShelfVisitStartsFreshAndReturnsToThatShelf() {
        val state = state()
        state.navigateTo(HomeDestination.AddBooks)
        val oldNotice = noticeBelongsToVisit(state)
        state.navigateTo(HomeDestination.CatalogueSources)
        assertTrue(state.visitLibraryFromCatalogue())
        state.navigateTo(HomeDestination.AddBooks)
        assertFalse(oldNotice())
        state.navigateTo(HomeDestination.CatalogueSources)
        assertTrue(state.goBack())
        assertEquals(HomeDestination.AddBooks, state.currentDestination)
        assertTrue(state.goBack())
        assertEquals(HomeDestination.LibraryVisit(), state.currentDestination)
        assertTrue(state.goBack())
        assertEquals(HomeDestination.CatalogueSources, state.currentDestination)
    }

    @Test
    fun `a child page pushed on Add books keeps the notice`() {
        val state = state()
        state.navigateTo(HomeDestination.AddBooks)
        val keepNotice = noticeBelongsToVisit(state)
        state.navigateTo(HomeDestination.CatalogueSources)
        assertTrue(keepNotice())
    }

    @Test
    fun `coming back from the child page still keeps the notice`() {
        val state = state()
        state.navigateTo(HomeDestination.AddBooks)
        val keepNotice = noticeBelongsToVisit(state)
        state.navigateTo(HomeDestination.CatalogueSources)
        state.goBack()
        assertTrue(keepNotice())
    }

    @Test
    fun `Back to the Library clears the notice`() {
        val state = state()
        state.navigateTo(HomeDestination.AddBooks)
        state.goBack()
        assertNull(state.activeAddBooksVisit)
    }

    @Test
    fun `an unchanged stack as on rotation keeps the notice`() {
        val state = state()
        state.navigateTo(HomeDestination.AddBooks)
        val keepNotice = noticeBelongsToVisit(state)
        assertTrue(keepNotice())
    }

    @Test
    fun `a fresh visit after Back clears at the leave and may keep on the new visit`() {
        val state = state()
        state.navigateTo(HomeDestination.AddBooks)
        state.goBack()
        assertNull(state.activeAddBooksVisit)
        state.navigateTo(HomeDestination.AddBooks)
        assertNotNull(state.activeAddBooksVisit)
    }

    @Test
    fun `a Library reselect under a child invalidates the old notice after reopening`() {
        val state = state()
        state.navigateTo(HomeDestination.AddBooks)
        val keepNotice = noticeBelongsToVisit(state)
        state.navigateTo(HomeDestination.CatalogueSources)
        assertTrue(keepNotice())

        state.reselectTab()
        assertEquals(HomeDestination.BooksList, state.currentDestination)
        state.navigateTo(HomeDestination.AddBooks)

        assertFalse(keepNotice())
    }

    @Test
    fun `a profile reset under a child invalidates the old notice after reopening`() {
        val state = state()
        state.navigateTo(HomeDestination.AddBooks)
        val keepNotice = noticeBelongsToVisit(state)
        state.navigateTo(HomeDestination.CatalogueSources)
        assertTrue(keepNotice())

        state.resetAllStacks()
        assertEquals(HomeDestination.BooksList, state.currentDestination)
        state.navigateTo(HomeDestination.AddBooks)

        assertFalse(keepNotice())
    }

    @Test
    fun `leaving Library ends the visit even though the child and Add books stay on the stack`() {
        val state = state()
        state.navigateTo(HomeDestination.AddBooks)
        val keepNotice = noticeBelongsToVisit(state)
        state.navigateTo(HomeDestination.CatalogueSources)
        assertTrue(keepNotice())

        state.switchTab(HomeTab.You)
        state.switchTab(HomeTab.Library)
        assertEquals(HomeDestination.CatalogueSources, state.currentDestination)
        state.goBack()
        assertEquals(HomeDestination.AddBooks, state.currentDestination)

        assertFalse(keepNotice())
    }
}

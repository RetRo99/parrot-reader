package com.retro99.home.ui.navigation

import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.toMutableStateList
import com.retro99.books.domain.model.BookType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SiteHistoryMoveTest {
    private val library = HomeDestination.BooksList
    private val add = HomeDestination.AddBooks
    private val reader = HomeDestination.Reader("local", "b", BookType.EBOOK)

    @Test
    fun aPageThatTookTheOpenPagesPlaceReplacesItsHistoryEntry() =
        assertEquals(SiteHistoryMove.Replace, siteHistoryMove(listOf(library, add), listOf(library, reader), sameTab = true))

    @Test
    fun aNewPageAddsAnEntry() =
        assertEquals(SiteHistoryMove.Push, siteHistoryMove(listOf(library), listOf(library, add), sameTab = true))

    @Test
    fun theAppsOwnBackAddsAnEntry() =
        assertEquals(SiteHistoryMove.Push, siteHistoryMove(listOf(library, add), listOf(library), sameTab = true))

    @Test
    fun anotherTabAddsAnEntry() =
        assertEquals(SiteHistoryMove.Push, siteHistoryMove(listOf(library, add), listOf(HomeTab.You.startDestination, reader), sameTab = false))

    @Test
    fun aTabRootIsNeverReplaced() =
        assertEquals(SiteHistoryMove.Push, siteHistoryMove(listOf(library), listOf(reader), sameTab = true))

    @Test
    fun browserBackAfterAPasteImportGivesTheLibrary() {
        val state = HomeNavigationStateHolder(
            startTab = HomeTab.DEFAULT,
            currentTabState = mutableStateOf(HomeTab.DEFAULT),
            backStacks = HomeTab.entries.associateWith { listOf(it.startDestination).toMutableStateList() },
        )
        state.navigateTo(add, popToExisting = false)
        val before = state.currentBackStack.toList()
        state.navigateTo(reader, popToExisting = false)

        // History is /library, /read: Back lands on the page the app's own Back shows, the Library.
        assertEquals(SiteHistoryMove.Replace, siteHistoryMove(before, state.currentBackStack.toList(), sameTab = true))
        assertEquals(library, state.backDestination)
        assertTrue(state.goBack())
        assertEquals(library, state.currentDestination)
    }
}

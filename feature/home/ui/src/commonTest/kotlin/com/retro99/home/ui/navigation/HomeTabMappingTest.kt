package com.retro99.home.ui.navigation

import com.retro99.books.domain.model.BookType
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.saveable.SaverScope
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Which of the four tabs (Home, Library, Saved, You) shows a page, and where links and old saved names land. */
class HomeTabMappingTest {
    @Test
    fun `the app has four tabs in one order`() {
        assertEquals(listOf(HomeTab.Home, HomeTab.Library, HomeTab.Saved, HomeTab.You), HomeTab.entries)
    }

    @Test
    fun `every tab opens on a page that belongs to it`() {
        HomeTab.entries.forEach { tab -> assertEquals(tab, tab.startDestination.ownerTab(), "tab $tab") }
    }

    @Test
    fun `Series is a Library view`() {
        assertEquals(HomeTab.Library, HomeDestination.SeriesList.ownerTab())
        assertEquals(HomeTab.Library, HomeDestination.SeriesDetail("s", "Dune").ownerTab())
    }

    @Test
    fun `Statistics and every Settings page are inside You`() {
        listOf(
            HomeDestination.Statistics, HomeDestination.AppSettings, HomeDestination.ServerManagement,
            HomeDestination.SyncAndBackup, HomeDestination.Diagnostics, HomeDestination.RecapSettings,
            HomeDestination.Readwise, HomeDestination.KosyncSync, HomeDestination.Hardcover, HomeDestination.CloudPreparedAudio,
        ).plus(SettingsSection.entries.map(HomeDestination::SettingsSectionPage)).forEach { page ->
            assertEquals(HomeTab.You, page.ownerTab(), "page $page")
        }
    }

    @Test
    fun `the notes of all books are Saved and one book's notes stay where they were asked`() {
        assertEquals(HomeTab.Saved, HomeDestination.NotesHighlights().ownerTab())
        assertNull(HomeDestination.NotesHighlights("library:abc").ownerTab())
    }

    @Test
    fun `pages that sit over a tab have no tab of their own`() {
        listOf(
            HomeDestination.BookDetail("s", "b"),
            HomeDestination.Reader("s", "b", BookType.EBOOK),
            HomeDestination.Settings,
            HomeDestination.CatalogueSources,
            HomeDestination.CatalogueDownloads,
            HomeDestination.LinkReview,
            HomeDestination.Dropbox(),
        ).forEach { page -> assertNull(page.ownerTab(), "page $page") }
    }

    @Test
    fun `a link to a page opens its tab and a link to a loose page stays on the current one`() {
        assertEquals(HomeTab.You, HomeDestination.ServerManagement.linkTab(HomeTab.Library))
        assertEquals(HomeTab.Library, HomeDestination.SeriesList.linkTab(HomeTab.You))
        assertEquals(HomeTab.Saved, HomeDestination.BookDetail("s", "b").linkTab(HomeTab.Saved))
    }

    @Test
    fun `a book opened from a link the widget or a notification sits over the Library`() {
        assertEquals(HomeTab.Library, HomeTab.READER_LINK)
        assertEquals(
            HomeTab.READER_LINK,
            HomeNavigationEvent.NavigateToReaderReplacing("s", "b", BookType.EBOOK).tab,
        )
    }

    @Test
    fun `the app opens on a tab that has a screen of its own`() {
        assertEquals(HomeTab.Library, HomeTab.DEFAULT)
    }

    @Test
    fun `tab names saved by an older version open the tab that now holds them`() {
        assertEquals(HomeTab.Library, homeTabFromSavedName("Books"))
        assertEquals(HomeTab.Library, homeTabFromSavedName("Series"))
        assertEquals(HomeTab.Saved, homeTabFromSavedName("Notes"))
        assertEquals(HomeTab.You, homeTabFromSavedName("Statistics"))
        assertEquals(HomeTab.You, homeTabFromSavedName("Settings"))
    }

    @Test
    fun `a saved name of today's tabs is read back and an unknown one opens the default`() {
        HomeTab.entries.forEach { tab -> assertEquals(tab, homeTabFromSavedName(tab.name)) }
        assertEquals(HomeTab.DEFAULT, homeTabFromSavedName("Nope"))
        assertEquals(HomeTab.DEFAULT, homeTabFromSavedName(""))
    }
}

/** A saved back stack survives process death through the saver, new pages included. */
class HomeBackStackSaverTest {
    @Test
    fun `a back stack holding Home and You round trips through the saver`() {
        val stack = mutableStateListOf<HomeDestination>(
            HomeDestination.HomeScreen,
            HomeDestination.You,
            HomeDestination.Statistics,
            HomeDestination.SeriesList,
        )
        val saved = with(HomeDestinationListSaver) { SaverScope { true }.save(stack) }!!
        assertEquals(stack.toList(), HomeDestinationListSaver.restore(saved)!!.toList())
    }

    @Test
    fun `a saved tab restores from every form an older version could have stored`() {
        assertEquals(HomeTab.Saved, restoreSavedHomeTab("Notes"))
        assertEquals(HomeTab.Library, restoreSavedHomeTab("Books"))
        assertEquals(HomeTab.You, restoreSavedHomeTab(HomeTab.You))
        assertEquals(HomeTab.You, restoreSavedHomeTab("You"))
        assertEquals(HomeTab.DEFAULT, restoreSavedHomeTab(42))
        assertEquals(HomeTab.DEFAULT, restoreSavedHomeTab(null))
    }
}

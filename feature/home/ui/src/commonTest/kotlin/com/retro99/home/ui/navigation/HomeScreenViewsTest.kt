package com.retro99.home.ui.navigation

import com.retro99.analytics.api.AppScreen
import com.retro99.analytics.api.ScreenNavigationMethod
import com.retro99.analytics.api.ScreenView
import com.retro99.analytics.api.ScreenViewTracker
import com.retro99.analytics.testing.RecordingAnalytics
import com.retro99.books.domain.model.BookType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class HomeScreenViewsTest {
    @Test
    fun tabRootsAndPagesMapToBoundedScreenNames() {
        assertEquals(AppScreen.BooksLibrary, HomeDestination.BooksList.appScreen())
        assertEquals(AppScreen.Series, HomeDestination.SeriesList.appScreen())
        assertEquals(AppScreen.Statistics, HomeDestination.Statistics.appScreen())
        assertEquals(AppScreen.AppSettings, HomeDestination.AppSettings.appScreen())
        assertEquals(AppScreen.ReaderSettings, HomeDestination.Settings.appScreen())
        assertEquals(AppScreen.ServerManagement, HomeDestination.ServerManagement.appScreen())
        assertEquals(AppScreen.SyncAndBackup, HomeDestination.SyncAndBackup.appScreen())
        assertEquals(AppScreen.Diagnostics, HomeDestination.Diagnostics.appScreen())
        assertEquals(AppScreen.Catalogue, HomeDestination.CatalogueSources.appScreen())
        assertEquals(AppScreen.Catalogue, HomeDestination.ConnectSource.appScreen())
        assertEquals(AppScreen.Catalogue, HomeDestination.AddCatalogue().appScreen())
        assertEquals(AppScreen.SavedItems, HomeDestination.NotesHighlights().appScreen())
    }

    @Test
    fun pagesWithIdentitiesMapWithoutCarryingThem() {
        assertEquals(
            AppScreen.BookDetail,
            HomeDestination.BookDetail(serverId = "private-server", bookUuid = "private-book").appScreen(),
        )
        assertEquals(
            AppScreen.SeriesDetail,
            HomeDestination.SeriesDetail(seriesUuid = "private-series", seriesName = "Private").appScreen(),
        )
        assertEquals(
            AppScreen.Reader,
            HomeDestination.Reader(
                serverId = "private-server",
                bookUuid = "private-book",
                bookType = BookType.EBOOK,
            ).appScreen(),
        )
    }

    @Test
    fun settingsSectionsAreProfilesOrAppSettings() {
        assertEquals(AppScreen.Profiles, HomeDestination.SettingsSectionPage(SettingsSection.Profile).appScreen())
        assertEquals(AppScreen.AppSettings, HomeDestination.SettingsSectionPage(SettingsSection.Reading).appScreen())
    }

    @Test
    fun theAddBooksPageHasItsOwnScreenName() {
        assertEquals(AppScreen.AddBooks, HomeDestination.AddBooks.appScreen())
    }

    @Test
    fun stepsOfThePageBeforeSendNoScreenOfTheirOwn() {
        assertNull(HomeDestination.LinkReview.appScreen())
        assertNull(HomeDestination.RecapSettings.appScreen())
        assertNull(HomeDestination.Readwise.appScreen())
        assertNull(HomeDestination.KosyncSync.appScreen())
        assertNull(HomeDestination.Hardcover.appScreen())
    }

    @Test
    fun reselectingTheTabOnADeepPageReportsOnlyTheTopScreenItShows() {
        val analytics = RecordingAnalytics()
        val tracker = ScreenViewTracker(analytics)
        val root = HomeDestination.BooksList
        val book = HomeDestination.BookDetail("local", "book")
        tracker.show(AppScreen.BooksLibrary, screenViewKey(HomeTab.Library, root))
        tracker.show(AppScreen.BookDetail, screenViewKey(HomeTab.Library, book), ScreenNavigationMethod.Open)
        analytics.events.clear()

        tracker.reportTabReselect(HomeTab.Library, listOf(root, book), poppingToRoot = true)
        // The tab then shows its top screen, which reports itself as reached by Back (HomeNavigation).
        tracker.show(AppScreen.BooksLibrary, screenViewKey(HomeTab.Library, root), ScreenNavigationMethod.Back)

        assertEquals(
            listOf(ScreenView(AppScreen.BooksLibrary, AppScreen.BookDetail, ScreenNavigationMethod.TabReselect)),
            analytics.events.toList(),
        )
    }

    @Test
    fun reselectingTheTabOnItsTopScreenReportsItAgainAsBefore() {
        val analytics = RecordingAnalytics()
        val tracker = ScreenViewTracker(analytics)
        val root = HomeDestination.BooksList
        tracker.show(AppScreen.BooksLibrary, screenViewKey(HomeTab.Library, root))
        analytics.events.clear()

        tracker.reportTabReselect(HomeTab.Library, listOf(root), poppingToRoot = false)

        assertEquals(
            listOf(ScreenView(AppScreen.BooksLibrary, AppScreen.BooksLibrary, ScreenNavigationMethod.TabReselect)),
            analytics.events.toList(),
        )
    }

    @Test
    fun reselectingTheTabOnAnUntrackedDeepPageReportsTheTopScreenOnce() {
        val analytics = RecordingAnalytics()
        val tracker = ScreenViewTracker(analytics)
        val root = HomeDestination.BooksList
        // LinkReview sends no screen_view of its own: the tracker still holds the Library.
        tracker.show(AppScreen.BooksLibrary, screenViewKey(HomeTab.Library, root))
        analytics.events.clear()

        tracker.reportTabReselect(HomeTab.Library, listOf(root, HomeDestination.LinkReview), poppingToRoot = true)
        tracker.show(AppScreen.BooksLibrary, screenViewKey(HomeTab.Library, root), ScreenNavigationMethod.Back)

        assertEquals(
            listOf(ScreenView(AppScreen.BooksLibrary, AppScreen.BooksLibrary, ScreenNavigationMethod.TabReselect)),
            analytics.events.toList(),
        )
    }

    @Test
    fun reselectingWhereTheTabStaysOnItsDeepPageReportsThatPageAgain() {
        val analytics = RecordingAnalytics()
        val tracker = ScreenViewTracker(analytics)
        val root = HomeDestination.BooksList
        val book = HomeDestination.BookDetail("local", "book")
        tracker.show(AppScreen.BooksLibrary, screenViewKey(HomeTab.Library, root))
        tracker.show(AppScreen.BookDetail, screenViewKey(HomeTab.Library, book), ScreenNavigationMethod.Open)
        analytics.events.clear()

        // The narrow web: the tap leaves the page where it is (browser history walks the pages).
        tracker.reportTabReselect(HomeTab.Library, listOf(root, book), poppingToRoot = false)

        assertEquals(
            listOf(ScreenView(AppScreen.BookDetail, AppScreen.BookDetail, ScreenNavigationMethod.TabReselect)),
            analytics.events.toList(),
        )
    }
}

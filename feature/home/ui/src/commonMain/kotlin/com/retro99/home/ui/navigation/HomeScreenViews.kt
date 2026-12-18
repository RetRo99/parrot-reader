package com.retro99.home.ui.navigation

import com.retro99.analytics.api.AppScreen
import com.retro99.analytics.api.ScreenNavigationMethod
import com.retro99.analytics.api.ScreenViewTracker

/**
 * The `screen_view` name of a home destination. Null for pages that are steps of the page before
 * them (editing a book's details, linking copies, reading positions, recap and Readwise
 * settings): they send no `screen_view` of their own.
 */
internal fun HomeDestination.appScreen(): AppScreen? = when (this) {
    HomeDestination.HomeScreen -> AppScreen.Home
    HomeDestination.You -> AppScreen.You
    HomeDestination.BooksList, is HomeDestination.LibraryVisit -> AppScreen.BooksLibrary
    HomeDestination.SeriesList -> AppScreen.Series
    is HomeDestination.BookDetail -> AppScreen.BookDetail
    is HomeDestination.SeriesDetail -> AppScreen.SeriesDetail
    is HomeDestination.Reader -> AppScreen.Reader
    is HomeDestination.NotesHighlights -> AppScreen.SavedItems
    HomeDestination.Settings -> AppScreen.ReaderSettings
    HomeDestination.AppSettings -> AppScreen.AppSettings
    is HomeDestination.SettingsSectionPage ->
        if (section == SettingsSection.Profile) AppScreen.Profiles else AppScreen.AppSettings
    HomeDestination.ServerManagement -> AppScreen.ServerManagement
    HomeDestination.SyncAndBackup -> AppScreen.SyncAndBackup
    HomeDestination.Diagnostics -> AppScreen.Diagnostics
    HomeDestination.Statistics -> AppScreen.Statistics
    HomeDestination.AddBooks -> AppScreen.AddBooks
    is HomeDestination.Dropbox,
    HomeDestination.CatalogueSources,
    is HomeDestination.FreeBooksPreset,
    HomeDestination.ConnectSource,
    is HomeDestination.AddCatalogue,
    is HomeDestination.CatalogueBrowse,
    is HomeDestination.CataloguePublication,
    HomeDestination.CatalogueDownloads,
    is HomeDestination.CatalogueSettings,
    -> AppScreen.Catalogue
    is HomeDestination.EditDetails,
    is HomeDestination.LinkPicker,
    is HomeDestination.Positions,
    HomeDestination.LinkReview,
    HomeDestination.RecapSettings,
    HomeDestination.Readwise,
    HomeDestination.Hardcover,
    HomeDestination.KosyncSync,
    HomeDestination.CloudPreparedAudio,
    -> null
}

/** What tells one home page's `screen_view` report from another's: the same page in two tabs differs. */
internal fun screenViewKey(tab: HomeTab, destination: HomeDestination): Any = tab to destination

/**
 * The user tapped [tab], the tab on screen, whose stack is [backStack] before the tap; one
 * `screen_view` goes out, for the screen left showing. When the tab goes back to its top screen
 * ([poppingToRoot]) from a page with its own report, that top screen's report carries the
 * reselect; otherwise (the top screen itself, a page that stays, or steps such as LinkReview that
 * send nothing, so the top screen is still the one reported) the screen shown is reported again.
 */
internal fun ScreenViewTracker.reportTabReselect(tab: HomeTab, backStack: List<HomeDestination>, poppingToRoot: Boolean) {
    if (poppingToRoot && backStack.drop(1).any { it.appScreen() != null }) {
        expect(ScreenNavigationMethod.TabReselect, key = screenViewKey(tab, backStack.first()))
    } else {
        reselectTab()
    }
}

package com.retro99.home.ui.navigation

/**
 * The tab that shows this page when it is opened from outside the tabs: a web address, a link, a
 * restored session. Null for a page that sits over whatever tab the user is on (a book's page, its
 * notes, a catalogue page): it opens there, as in the app.
 */
fun HomeDestination.ownerTab(): HomeTab? = when (this) {
    HomeDestination.HomeScreen -> HomeTab.Home
    HomeDestination.BooksList,
    HomeDestination.SeriesList,
    is HomeDestination.SeriesDetail,
    -> HomeTab.Library
    // One book's notes (a book key) open over the tab they were asked from.
    is HomeDestination.NotesHighlights -> if (bookKey == null) HomeTab.Saved else null
    HomeDestination.You,
    HomeDestination.Statistics,
    HomeDestination.AppSettings,
    is HomeDestination.SettingsSectionPage,
    HomeDestination.ServerManagement,
    HomeDestination.SyncAndBackup,
    HomeDestination.Diagnostics,
    HomeDestination.RecapSettings,
    HomeDestination.Readwise,
    HomeDestination.KosyncSync,
    HomeDestination.Hardcover,
    HomeDestination.CloudPreparedAudio,
    -> HomeTab.You
    else -> null
}

/** The tab a link to this page opens: the page's own tab, else [current]. */
fun HomeDestination.linkTab(current: HomeTab): HomeTab = ownerTab() ?: current

/**
 * The tab a name saved by an older version means. Until 2026-11 the tabs were Books, Series, Notes,
 * Statistics and Settings (a web session or saved state may still hold one); an unknown name opens
 * the default tab rather than failing.
 */
fun homeTabFromSavedName(name: String): HomeTab = when (name) {
    "Books", "Series" -> HomeTab.Library
    "Notes" -> HomeTab.Saved
    "Statistics", "Settings" -> HomeTab.You
    else -> HomeTab.entries.firstOrNull { it.name == name } ?: HomeTab.DEFAULT
}

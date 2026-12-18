package com.retro99.home.ui.navigation

/** Bounded route context attached to an actual Server Management destination exposure. */
internal data class ServerManagementExposureContext(
    val sourceScreen: String,
    val entryPoint: String,
)

internal fun serverManagementExposureContext(
    previousDestination: HomeDestination?,
): ServerManagementExposureContext = when (previousDestination) {
    HomeDestination.AppSettings -> ServerManagementExposureContext(
        sourceScreen = "app_settings",
        entryPoint = "servers_row",
    )
    null -> ServerManagementExposureContext(
        sourceScreen = "home",
        entryPoint = "route_restore",
    )
    else -> ServerManagementExposureContext(
        sourceScreen = previousDestination.analyticsScreenName(),
        entryPoint = "in_app_navigation",
    )
}

internal fun HomeDestination.analyticsScreenName(): String = when (this) {
    HomeDestination.HomeScreen -> "home"
    HomeDestination.You -> "you"
    HomeDestination.BooksList, is HomeDestination.LibraryVisit -> "books"
    HomeDestination.SeriesList -> "series"
    HomeDestination.AddBooks -> "add_books"
    is HomeDestination.BookDetail -> "book_detail"
    is HomeDestination.EditDetails -> "edit_details"
    is HomeDestination.LinkPicker -> "link_picker"
    is HomeDestination.Positions -> "reading_positions"
    HomeDestination.LinkReview -> "link_review"
    is HomeDestination.NotesHighlights -> "notes_highlights"
    is HomeDestination.SeriesDetail -> "series_detail"
    is HomeDestination.Reader -> "reader"
    HomeDestination.Settings -> "reader_settings"
    HomeDestination.AppSettings -> "app_settings"
    is HomeDestination.SettingsSectionPage -> "app_settings"
    HomeDestination.RecapSettings -> "recap_settings"
    HomeDestination.ServerManagement -> "server_management"
    HomeDestination.SyncAndBackup -> "sync_and_backup"
    HomeDestination.Diagnostics -> "diagnostics"
    HomeDestination.Readwise -> "readwise"
    HomeDestination.Hardcover -> "hardcover"
    HomeDestination.KosyncSync -> "kosync_sync"
    HomeDestination.CloudPreparedAudio -> "cloud_prepared_audio"
    HomeDestination.Statistics -> "statistics"
    HomeDestination.CatalogueSources -> "catalogue_sources"
    is HomeDestination.FreeBooksPreset -> "free_books_preset"
    HomeDestination.ConnectSource -> "connect_source"
    is HomeDestination.AddCatalogue -> "add_catalogue"
    is HomeDestination.Dropbox -> "dropbox"
    is HomeDestination.CatalogueBrowse -> "catalogue_browse"
    is HomeDestination.CataloguePublication -> "catalogue_publication"
    HomeDestination.CatalogueDownloads -> "catalogue_downloads"
    is HomeDestination.CatalogueSettings -> "catalogue_settings"
}

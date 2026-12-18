package com.retro99.home.ui.navigation

import com.retro99.base.server.ServerType

/** Where an add-a-server login was opened from; sent on as the login's source screen and entry point, and the server type it opens on. */
enum class AddServerEntry(val sourceScreen: String, val entryPoint: String, val serverType: ServerType? = null) {
    Dock("library", "dock_connect_server"),
    WebHeader("library", "web_header_from_server"),
    ConnectAudiobookshelf("add_books", "connect_source_audiobookshelf", ServerType.Audiobookshelf),
    ConnectStoryteller("add_books", "connect_source_storyteller", ServerType.Storyteller),
}

/** Where a row of the Add books page's Your sources opens: a working catalogue its browse page, a Dropbox its page, a library server its page in the server list, a catalogue that needs attention its settings. */
internal fun addSourceDestination(row: com.retro99.settings.ui.sources.AddSourceRow): HomeDestination = when (row.target) {
    com.retro99.settings.ui.sources.AddSourceTarget.CatalogueBrowse -> HomeDestination.CatalogueBrowse(row.sourceId)
    com.retro99.settings.ui.sources.AddSourceTarget.Dropbox -> HomeDestination.Dropbox(pickServerId = row.sourceId)
    com.retro99.settings.ui.sources.AddSourceTarget.CatalogueSettings -> HomeDestination.CatalogueSettings(row.sourceId)
    // The server list, with that server's page open on it (addSourceServerToOpen).
    com.retro99.settings.ui.sources.AddSourceTarget.ServerDetail -> HomeDestination.ServerManagement
}

/** Where a source picked at the end of setup opens: a page of the app, or the add-a-server login. */
sealed interface SetupSourceRoute {
    data class Page(val destination: HomeDestination) : SetupSourceRoute
    data class Server(val entry: AddServerEntry) : SetupSourceRoute
}

/** Each setup source's existing connect screen; null for a source setup does not list. */
fun setupSourceRoute(source: com.retro99.onboarding.domain.SetupSource): SetupSourceRoute? = when (source) {
    com.retro99.onboarding.domain.SetupSource.Storyteller -> SetupSourceRoute.Server(AddServerEntry.ConnectStoryteller)
    com.retro99.onboarding.domain.SetupSource.Audiobookshelf -> SetupSourceRoute.Server(AddServerEntry.ConnectAudiobookshelf)
    com.retro99.onboarding.domain.SetupSource.Opds -> SetupSourceRoute.Page(HomeDestination.AddCatalogue())
    com.retro99.onboarding.domain.SetupSource.Dropbox -> SetupSourceRoute.Page(HomeDestination.Dropbox())
    com.retro99.onboarding.domain.SetupSource.ParrotCloud, com.retro99.onboarding.domain.SetupSource.Kosync -> null // not a setup source
}

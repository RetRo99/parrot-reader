package com.retro99.home.ui.navigation

import com.retro99.base.server.ServerType
import kotlin.test.Test
import kotlin.test.assertEquals

/** Each entry point to the add-a-server login says where it came from, so add_server_button is not inflated. */
class AddServerEntryTest {
    @Test fun dock_tags_itself() =
        assertEquals("library" to "dock_connect_server", AddServerEntry.Dock.run { sourceScreen to entryPoint })

    @Test fun web_header_tags_itself() =
        assertEquals("library" to "web_header_from_server", AddServerEntry.WebHeader.run { sourceScreen to entryPoint })

    @Test fun connect_source_entries_tag_themselves_and_carry_the_type_the_login_opens_on() {
        assertEquals(Triple("add_books", "connect_source_audiobookshelf", ServerType.Audiobookshelf), AddServerEntry.ConnectAudiobookshelf.run { Triple(sourceScreen, entryPoint, serverType) })
        assertEquals(Triple("add_books", "connect_source_storyteller", ServerType.Storyteller), AddServerEntry.ConnectStoryteller.run { Triple(sourceScreen, entryPoint, serverType) })
        assertEquals(null, AddServerEntry.Dock.serverType)
    }
}

/** Redesign A6: with the Libraries door and the Dropbox door gone, a connected source row is how the server list and Dropbox are reached. */
class AddSourceDestinationTest {
    private fun row(target: com.retro99.settings.ui.sources.AddSourceTarget, id: String = "s1") =
        com.retro99.settings.ui.sources.AddSourceRow("k:$id", "Name", id, null, target)

    @Test fun a_server_row_opens_the_server_list_with_that_server_shown() =
        assertEquals(HomeDestination.ServerManagement, addSourceDestination(row(com.retro99.settings.ui.sources.AddSourceTarget.ServerDetail)))

    @Test fun a_catalogue_that_needs_attention_opens_its_settings() =
        assertEquals(HomeDestination.CatalogueSettings("c1"), addSourceDestination(row(com.retro99.settings.ui.sources.AddSourceTarget.CatalogueSettings, "c1")))

    @Test fun a_dropbox_row_opens_that_dropbox() =
        assertEquals(HomeDestination.Dropbox(pickServerId = "d1"), addSourceDestination(row(com.retro99.settings.ui.sources.AddSourceTarget.Dropbox, "d1")))

    @Test fun a_working_catalogue_row_opens_its_browse_page() =
        assertEquals(HomeDestination.CatalogueBrowse("c1"), addSourceDestination(row(com.retro99.settings.ui.sources.AddSourceTarget.CatalogueBrowse, "c1")))
}

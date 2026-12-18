package com.retro99.settings.ui.sources

import com.retro99.base.ui.compose.StatusKind
import com.retro99.base.ui.compose.StatusText
import com.retro99.server.api.CatalogueAccessStatus
import com.retro99.server.api.CatalogueErrorKind
import com.retro99.server.api.CatalogueLastCheck
import com.retro99.server.api.ServerAccessState
import com.retro99.server.api.ServerAuthState
import com.retro99.server.api.ServerType
import com.retro99.base.server.isCatalogue
import com.retro99.settings.ui.servers.CatalogueSourceUiModel
import com.retro99.settings.ui.servers.model.ServerUiModel
import com.retro99.settings.ui.servers.model.ServerWithStatusUiModel
import com.retro99.translations.StringRes
import resources.translations.*
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Redesign A6: which sources the Add books page lists, with what words, and where each row goes. */
class AddBooksSourcesTest {
    private fun server(id: String, type: ServerType, auth: ServerAuthState = ServerAuthState.Authenticated(id, "rok", 0L)) =
        ServerWithStatusUiModel(ServerUiModel(id, "Name $id", type, ""), auth)

    private fun catalogue(id: String, access: ServerAccessState, type: ServerType = ServerType.Webdav) =
        CatalogueSourceUiModel(ServerUiModel(id, "Cat $id", type, ""), CatalogueAccessStatus(access = access))

    // First-time guide, part 2: the Connect screen's empty state and its done line need a count.
    @Test
    fun `the connected count is unknown while the list loads and the sources shown after`() {
        assertNull(connectedSourceCount(com.retro99.settings.ui.servers.ServerManagementViewState(isLoading = true)))
        assertEquals(0, connectedSourceCount(com.retro99.settings.ui.servers.ServerManagementViewState(isLoading = false)))
        val state = com.retro99.settings.ui.servers.ServerManagementViewState(
            isLoading = false,
            servers = listOf(server("a", ServerType.Storyteller), server("c", ServerType.ParrotCloud)),
            catalogueSources = listOf(catalogue("ok", ServerAccessState.Public)),
        )
        assertEquals(2, connectedSourceCount(state))
    }

    @Test
    fun `saved OPDS catalogues appear only in Browse catalogues while WebDAV stays in Your sources`() {
        val opds = catalogue("public", ServerAccessState.Public, ServerType.Opds)
        val webdav = catalogue("files", ServerAccessState.Public)
        assertEquals(listOf("files"), addBooksSourceRows(emptyList(), listOf(opds, webdav)).map { it.sourceId })
    }

    @Test
    fun `no sources gives no rows`() {
        assertEquals(emptyList(), addBooksSourceRows(emptyList(), emptyList()))
    }

    @Test
    fun `Parrot Cloud and the device itself are not sources of books to add`() {
        val rows = addBooksSourceRows(listOf(server("a", ServerType.Storyteller), server("c", ServerType.ParrotCloud), server("l", ServerType.Local)), emptyList())
        assertEquals(listOf("server:a"), rows.map { it.key })
    }

    @Test
    fun `a library server shows its status in words and opens its own page`() {
        val row = addBooksSourceRows(listOf(server("a", ServerType.Audiobookshelf)), emptyList()).single()
        assertEquals("Name a", row.title)
        assertEquals(AddSourceTarget.ServerDetail, row.target)
        assertEquals(StatusKind.Done, row.spec!!.kind)
        assertEquals(StatusText(StringRes.servers_status_connected, listOf("rok")), row.spec!!.headline)
    }

    @Test
    fun `a catalogue that works opens its browse page and one that needs attention opens its settings`() {
        val rows = addBooksSourceRows(emptyList(), listOf(catalogue("ok", ServerAccessState.Public), catalogue("off", ServerAccessState.TurnedOff)))
        assertEquals(listOf(AddSourceTarget.CatalogueBrowse, AddSourceTarget.CatalogueSettings), rows.map { it.target })
        assertEquals(listOf("ok", "off"), rows.map { it.sourceId })
    }

    @Test
    fun `a saved catalogue explains a current server failure`() {
        val source = catalogue("gutenberg", ServerAccessState.Public).copy(
            status = CatalogueAccessStatus(lastCheck = CatalogueLastCheck(
                lastSuccessAt = 10, lastError = CatalogueErrorKind.ServerError, lastErrorAt = 20,
            )),
        )

        val row = addBooksSourceRows(emptyList(), listOf(source)).single()

        assertEquals(AddSourceTarget.CatalogueSettings, row.target)
        assertEquals(StatusText(StringRes.catalogue_add_error_server_trouble), row.spec?.headline)
    }

    @Test
    fun `a set up Dropbox opens the Dropbox page and takes its status from the scan`() {
        val row = addBooksSourceRows(listOf(server("d", ServerType.Dropbox)), emptyList()).single()
        assertEquals(AddSourceTarget.Dropbox, row.target)
        assertNull(row.spec)
    }

    @Test
    fun `a server that needs a fix still shows words but no fix button here`() {
        val rows = addBooksSourceRows(
            listOf(server("a", ServerType.Storyteller, ServerAuthState.NotAuthenticated("a")), server("b", ServerType.Storyteller)),
            listOf(catalogue("c", ServerAccessState.SignInNeeded)),
            unreachableServerIds = setOf("b"),
        )
        assertEquals(3, rows.size)
        assertTrue(rows.all { it.spec!!.fix == null && it.spec!!.second == null })
        assertEquals(StatusText(StringRes.servers_status_signed_out), rows[0].spec!!.headline)
        assertEquals(StatusText(StringRes.servers_status_not_reachable), rows[1].spec!!.headline)
    }

    @Test
    fun `servers come before catalogues in the order they were added`() {
        val rows = addBooksSourceRows(listOf(server("a", ServerType.Storyteller), server("b", ServerType.Dropbox)), listOf(catalogue("x", ServerAccessState.Public)))
        assertEquals(listOf("server:a", "server:b", "catalogue:x"), rows.map { it.key })
    }

    @Test
    fun `a server whose sign-in just failed says the password was refused not just signed out`() {
        val signedOut = server("a", ServerType.Storyteller, ServerAuthState.NotAuthenticated("a"))
        val state = com.retro99.settings.ui.servers.ServerManagementViewState(isLoading = false, servers = listOf(signedOut))
        assertEquals(StatusText(StringRes.servers_status_signed_out), addBooksSourceRows(state).single().spec!!.headline)
        assertEquals(
            StatusText(StringRes.servers_status_password_rejected),
            addBooksSourceRows(state, failedLoginServerIds = setOf("a")).single().spec!!.headline,
        )
    }

    @Test
    fun `every library server type opens its own page`() {
        val types = ServerType.entries.filter { it != ServerType.ParrotCloud && it != ServerType.Local && it != ServerType.Dropbox && !it.isCatalogue }
        val rows = addBooksSourceRows(types.map { server(it.identifier, it) }, emptyList())
        assertEquals(types.size, rows.size)
        assertTrue(rows.all { it.target == AddSourceTarget.ServerDetail })
        assertEquals(types.map { it.identifier }, rows.map { addSourceServerToOpen(it) })
    }

    @Test
    fun `only a library server row names a server page to open`() {
        val rows = addBooksSourceRows(listOf(server("d", ServerType.Dropbox)), listOf(catalogue("ok", ServerAccessState.Public)))
        assertEquals(listOf<String?>(null, null), rows.map { addSourceServerToOpen(it) })
    }

    @Test
    fun `a server page is found by id and a removed server finds none`() {
        val servers = listOf(server("a", ServerType.Audiobookshelf), server("b", ServerType.Storyteller))
        assertEquals("b", detailServerFor(servers, "b")?.server?.id)
        assertNull(detailServerFor(servers, "gone"))
        assertNull(detailServerFor(servers, null))
    }
}

package com.retro99.settings.ui.sources

import com.retro99.base.ui.compose.StatusBar
import com.retro99.base.ui.compose.StatusKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import com.retro99.base.ui.compose.StatusText
import com.retro99.translations.StringRes
import resources.translations.*
import com.retro99.server.api.*
import com.retro99.settings.ui.servers.CatalogueSourceUiModel
import com.retro99.settings.ui.servers.model.*

class SourceStatusTest {
    @Test fun `every state has its own words`() {
        for ((state, text) in listOf(
            SourceState.Connected to StringRes.sources_connected,
            SourceState.Syncing to StringRes.sources_syncing,
            SourceState.Failed to StringRes.sources_failed,
            SourceState.SignedOut to StringRes.sources_signed_out,
            SourceState.NotSetUp to StringRes.sources_not_set_up,
            SourceState.Offline to StringRes.sources_offline,
            SourceState.Off to StringRes.sources_off,
            SourceState.Loading to StringRes.sources_loading,
        )) assertEquals(StatusText(text), sourceStatusLine(state, Unit).headline)
    }

    private fun server(id: String, type: ServerType) = ServerWithStatusUiModel(
        ServerUiModel(id, id, type, ""), ServerAuthState.NotAuthenticated(id),
    )

    @Test fun `fixed sources appear once beside every configured remote source`() {
        val catalogue = CatalogueSourceUiModel(ServerUiModel("catalogue-a", "Catalogue", ServerType.Opds, ""), CatalogueAccessStatus())
        assertEquals(listOf("cloud", "koreader", "readwise", "hardcover", "dropbox", "server:server-a", "server:server-b", "catalogue:catalogue-a"),
            sourceKeys(listOf(server("server-a", ServerType.Storyteller), server("server-b", ServerType.Audiobookshelf),
                server("cloud-record", ServerType.ParrotCloud), server("local", ServerType.Local)), listOf(catalogue)))
        assertEquals(listOf("cloud", "koreader", "readwise", "hardcover", "server:dropbox-a"),
            sourceKeys(listOf(server("dropbox-a", ServerType.Dropbox)), emptyList()))
        assertEquals(listOf("cloud", "koreader", "readwise", "hardcover", "dropbox"), sourceKeys(emptyList(), emptyList()))
        assertEquals(listOf("cloud", "koreader", "readwise", "hardcover"), sourceKeys(emptyList(), emptyList(), serversLoaded = false))
    }

    @Test fun `connected status has no repair`() {
        val line = sourceStatusLine(SourceState.Connected, "manage")
        assertEquals(StatusKind.Done, line.kind)
        assertNull(line.fix)
    }

    @Test fun `syncing status shows progress without a repair`() {
        val line = sourceStatusLine(SourceState.Syncing, "manage")
        assertEquals(StatusKind.Working, line.kind)
        assertEquals(StatusBar.Running, line.bar)
        assertNull(line.fix)
    }

    @Test fun `failed signed out and setup statuses preserve the fix action`() {
        for ((state, kind) in listOf(SourceState.Failed to StatusKind.Problem,
            SourceState.SignedOut to StatusKind.Note, SourceState.NotSetUp to StatusKind.Note,
            SourceState.Offline to StatusKind.Note, SourceState.Off to StatusKind.Note)) {
            val line = sourceStatusLine(state, "fix-${state.name}")
            assertEquals(kind, line.kind)
            assertEquals("fix-${state.name}", line.fix?.action)
        }
    }
}

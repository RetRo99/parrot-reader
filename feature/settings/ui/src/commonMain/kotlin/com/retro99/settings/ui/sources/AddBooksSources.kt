package com.retro99.settings.ui.sources

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.retro99.analytics.api.DiagnosticContext
import com.retro99.base.ui.compose.*
import com.retro99.catalogue.ui.settings.CatalogueLibraryAction
import com.retro99.catalogue.ui.settings.catalogueLibraryStatus
import com.retro99.server.api.ServerType
import com.retro99.settings.ui.servers.CatalogueSourceUiModel
import com.retro99.settings.ui.servers.ServerManagementViewModel
import com.retro99.settings.ui.servers.ServerManagementViewState
import com.retro99.settings.ui.servers.model.ServerWithStatusUiModel
import com.retro99.settings.ui.servers.serverSourceStatusLine
import com.retro99.settings.ui.servers.toStatus
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf
import resources.translations.*

/** Where a row of Your sources goes when it is opened (Redesign A6). */
enum class AddSourceTarget {
    /** A catalogue that works: its browse page. */
    CatalogueBrowse,

    /** A set up Dropbox: its page. */
    Dropbox,

    /** A library server (Audiobookshelf, Storyteller, ...): its own page. */
    ServerDetail,

    /** A catalogue that needs attention: its own settings page. */
    CatalogueSettings,
}

/** The server whose page a row opens (inside the server list), or null when the row opens somewhere else. */
fun addSourceServerToOpen(row: AddSourceRow): String? = row.sourceId.takeIf { row.target == AddSourceTarget.ServerDetail }

/** One row of Your sources. [spec] is null for Dropbox, whose status comes from its live scan. */
data class AddSourceRow(
    val key: String,
    val title: String,
    val sourceId: String,
    val spec: StatusLineSpec<Unit>?,
    val target: AddSourceTarget,
)

private fun <A> StatusLineSpec<A>.wordsOnly(): StatusLineSpec<Unit> =
    StatusLineSpec(kind = kind, icon = icon, headline = headline, detail = detail, bar = bar)

/** The server a server page asks for: null when it is no longer in the list (the list then shows). */
fun detailServerFor(servers: List<ServerWithStatusUiModel>, id: String?): ServerWithStatusUiModel? =
    servers.firstOrNull { it.server.id == id }

/** The servers (Parrot Cloud and this device are not sources of books to add) in the order added, then the catalogues. */
fun addBooksSourceRows(
    servers: List<ServerWithStatusUiModel>,
    catalogues: List<CatalogueSourceUiModel>,
    failedLoginServerIds: Set<String> = emptySet(),
    unreachableServerIds: Set<String> = emptySet(),
    offlineServerIds: Set<String> = emptySet(),
): List<AddSourceRow> =
    servers.filter { it.server.type != ServerType.ParrotCloud && it.server.type != ServerType.Local }.map { s ->
        val server = s.server
        val dropbox = server.type == ServerType.Dropbox
        val status = s.toStatus(server.id in failedLoginServerIds, server.id in unreachableServerIds, server.id in offlineServerIds)
        AddSourceRow(
            key = "server:${server.id}", title = server.name, sourceId = server.id,
            spec = if (dropbox) null else serverSourceStatusLine(status, server.type).wordsOnly(),
            target = if (dropbox) AddSourceTarget.Dropbox else AddSourceTarget.ServerDetail,
        )
    } + catalogues.filter { it.server.type != ServerType.Opds }.map { c ->
        val works = catalogueLibraryStatus(c.status, now = 0L).action == CatalogueLibraryAction.Browse
        AddSourceRow(
            key = "catalogue:${c.server.id}", title = c.server.name, sourceId = c.server.id,
            spec = catalogueSourceStatusLine(c.status).wordsOnly(),
            target = if (works) AddSourceTarget.CatalogueBrowse else AddSourceTarget.CatalogueSettings,
        )
    }

/** The rows for a loaded server list; a server whose sign-in just failed says so ([failedLoginServerIds], as Sync & sources does). */
fun addBooksSourceRows(state: ServerManagementViewState, failedLoginServerIds: Set<String> = emptySet()): List<AddSourceRow> =
    addBooksSourceRows(
        state.servers, state.catalogueSources, failedLoginServerIds = failedLoginServerIds,
        unreachableServerIds = state.unreachableServerIds, offlineServerIds = state.offlineServerIds,
    )

/** Your sources: each row is one screen reader stop with its status; empty says so once, with the Connect action. */
@Composable
fun AddBooksSourcesList(
    rows: List<AddSourceRow>,
    loading: Boolean,
    onOpen: (AddSourceRow) -> Unit,
    onConnect: () -> Unit,
    modifier: Modifier = Modifier,
    dropboxSpec: @Composable (String) -> StatusLineSpec<Unit> = { com.retro99.dropbox.ui.rememberDropboxSourceSpec(it) },
) {
    // SourceRow already uses EmberGroupCard's margin. Empty and loading messages have no card.
    val messageMargin = if (rows.isEmpty()) Modifier.padding(horizontal = 20.dp) else Modifier
    Column(modifier.fillMaxWidth().then(messageMargin), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        rows.forEach { row ->
            val spec = row.spec ?: dropboxSpec(row.sourceId)
            // Dropbox's Manage opens that Dropbox, as the row does; the other rows show words only (a fix lives in Sync & sources).
            SourceRow(row.title, Icons.Outlined.Dns, spec, onOpen = { onOpen(row) }, onAction = { onOpen(row) })
        }
        if (rows.isEmpty()) {
            if (loading) StatusLine(sourceStatusLine(SourceState.Loading, Unit), onAction = {})
            else Text(stringResource(StringRes.add_books_sources_empty), style = Ember.type.meta, color = Ember.colors.ink2)
        }
    }
}

/** The page's slot: the connected servers and accounts, read from the same list Sync & sources uses. */
@Composable
fun AddBooksSources(
    onOpen: (AddSourceRow) -> Unit,
    onConnect: () -> Unit,
    modifier: Modifier = Modifier,
    /** Servers whose sign-in just failed, as Sync & sources is told. */
    failedLoginServerIds: Set<String> = emptySet(),
) {
    val viewModel: ServerManagementViewModel = koinViewModel { parametersOf({ _: String?, _: Boolean -> }, { _: String, _: DiagnosticContext -> }) }
    val state by viewModel.viewState.collectAsState()
    AddBooksSourcesList(
        rows = addBooksSourceRows(state, failedLoginServerIds),
        loading = state.isLoading, onOpen = onOpen, onConnect = onConnect, modifier = modifier,
    )
}

/** How many sources are connected (the rows of Your sources); null while the list loads. */
fun connectedSourceCount(state: ServerManagementViewState): Int? = if (state.isLoading) null else addBooksSourceRows(state).size

/** [connectedSourceCount] for the screen that is open: the Connect screen's empty state and done line follow it. */
@Composable
fun rememberConnectedSourceCount(): Int? {
    val viewModel: ServerManagementViewModel = koinViewModel { parametersOf({ _: String?, _: Boolean -> }, { _: String, _: DiagnosticContext -> }) }
    val state by viewModel.viewState.collectAsState()
    return connectedSourceCount(state)
}

/** The setup sources connected now (by `SetupSource` id) for the screen that is open: null until the first real list is known. */
@Composable
fun rememberConnectedSetupSourceIds(): List<String>? {
    val sources: ConnectedSetupSources = org.koin.compose.koinInject()
    val ids by remember(sources) { sources.observe() }.collectAsState(null)
    return ids
}

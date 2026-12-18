package com.retro99.settings.ui.sources

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.unit.dp
import com.retro99.base.ui.compose.*
import org.jetbrains.compose.resources.stringResource
import com.retro99.translations.StringRes
import resources.translations.*
import com.retro99.server.api.ServerType
import com.retro99.settings.ui.servers.CatalogueSourceUiModel
import com.retro99.settings.ui.servers.model.ServerWithStatusUiModel

enum class SourceState { Connected, Syncing, Failed, SignedOut, NotSetUp, Offline, Off, Loading }

/** Fixed integrations stay discoverable even before the first source is added. */
fun sourceKeys(servers: List<ServerWithStatusUiModel>, catalogues: List<CatalogueSourceUiModel>, serversLoaded: Boolean = true): List<String> =
    // The fixed Dropbox row means "not set up", which is only known once the server list has loaded.
    // Sync services first (cloud, koreader, readwise, hardcover), then the libraries: Dropbox, servers, catalogues.
    listOf("cloud", "koreader", "readwise", "hardcover") +
        (if (!serversLoaded || servers.any { it.server.type == ServerType.Dropbox }) emptyList() else listOf("dropbox")) +
        servers.filter { it.server.type != ServerType.ParrotCloud && it.server.type != ServerType.Local }.map { "server:${it.server.id}" } +
        catalogues.map { "catalogue:${it.server.id}" }

/** The caller supplies the existing recovery action; this mapping never starts sync itself. */
fun <A> sourceStatusLine(state: SourceState, repair: A, identity: String? = null): StatusLineSpec<A> = StatusLineSpec(
    kind = when (state) {
        SourceState.Connected -> StatusKind.Done
        SourceState.Syncing, SourceState.Loading -> StatusKind.Working
        SourceState.Failed -> StatusKind.Problem
        else -> StatusKind.Note
    },
    icon = Icons.Outlined.Info,
    headline = if (state == SourceState.Connected && !identity.isNullOrBlank()) {
        // Who is connected stays on the row (Settings showed the account email, the servers list "Connected · name").
        StatusText(StringRes.servers_status_connected, listOf(identity))
    } else {
        val words = StatusText(when (state) {
            SourceState.Connected -> StringRes.sources_connected
            SourceState.Syncing -> StringRes.sources_syncing
            SourceState.Failed -> StringRes.sources_failed
            SourceState.SignedOut -> StringRes.sources_signed_out
            SourceState.NotSetUp -> StringRes.sources_not_set_up
            SourceState.Offline -> StringRes.sources_offline
            SourceState.Off -> StringRes.sources_off
            SourceState.Loading -> StringRes.sources_loading
        })
        if (identity.isNullOrBlank()) words else StatusText(StringRes.sources_state_with_identity, listOf(words, identity))
    },
    bar = if (state == SourceState.Syncing) StatusBar.Running else StatusBar.None,
    fix = when (state) {
        SourceState.Connected, SourceState.Syncing, SourceState.Loading -> null
        else -> StatusButton(StatusText(when (state) {
            SourceState.SignedOut -> StringRes.status_sign_in
            SourceState.NotSetUp -> StringRes.sources_connect
            SourceState.Offline -> StringRes.sources_check
            SourceState.Off -> StringRes.sources_manage
            else -> StringRes.sources_fix
        }), repair)
    },
)

/**
 * A source row: the title row and its status line. The title row is one node for a screen reader,
 * "Title, status", with the row's click, so the status is not a separate stop outside it.
 */
@Composable
fun <A> SourceRow(
    title: String,
    icon: ImageVector,
    spec: StatusLineSpec<A>,
    onOpen: () -> Unit,
    onAction: (A) -> Unit,
    statusModifier: Modifier = Modifier,
) {
    val status = spec.headline.resolve()
    EmberGroupCard {
        EmberSettingRow(
            title = title, subtitle = null, icon = icon, onClick = onOpen, trailing = { EmberChevron() },
            modifier = Modifier.clearAndSetSemantics {
                contentDescription = "$title, $status"
                role = Role.Button
                if (spec.kind == StatusKind.Problem || spec.kind == StatusKind.Done) liveRegion = LiveRegionMode.Polite
                onClick { onOpen(); true }
            },
        )
        Column(Modifier.padding(start = 20.dp, end = 20.dp, bottom = 12.dp)) {
            StatusLine(spec, onAction, modifier = statusModifier, readHeadline = false)
        }
    }
}

/**
 * Sync & sources: one plain row per service (inside the group card the caller draws), name and status in words and one chevron. The fix action (connect, try again, sign in)
 * lives on the service's own page, so every row looks the same.
 */
@Composable
fun SyncSourceRow(title: String, icon: ImageVector, spec: StatusLineSpec<*>, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    val status = spec.headline.resolve()
    EmberSettingRow(
        title = title, subtitle = status, icon = icon, onClick = onOpen, trailing = { EmberChevron() },
        modifier = modifier.clearAndSetSemantics {
            contentDescription = "$title, $status"
            role = Role.Button
            if (spec.kind == StatusKind.Problem || spec.kind == StatusKind.Done) liveRegion = LiveRegionMode.Polite
            onClick { onOpen(); true }
        },
    )
}

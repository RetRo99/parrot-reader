package com.retro99.dropbox.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.runtime.Composable
import com.retro99.base.ui.compose.*
import com.retro99.server.dropbox.DropboxPhase
import com.retro99.server.dropbox.DropboxStatus
import com.retro99.translations.StringRes
import resources.translations.*

/** A7 uses the same live scan state as the shelf without repeating its card status. */
@Composable
fun rememberDropboxSourceSpec(serverId: String): StatusLineSpec<Unit> {
    val status = rememberDropboxShelf().servers.firstOrNull { it.serverId == serverId }?.status
    return if (status == null) StatusLineSpec(StatusKind.Working, Icons.Outlined.Info, StatusText(StringRes.sources_loading))
    else dropboxSourceStatusLine(status)
}

fun dropboxSourceStatusLine(status: DropboxStatus): StatusLineSpec<Unit> {
    val working = status.phase is DropboxPhase.Scanning
    val problem = status.phase == DropboxPhase.Reconnect || status.phase == DropboxPhase.FolderGone ||
        status.phase == DropboxPhase.TeamLimit || status.needsWrite
    val setup = status.folderPath == null
    return StatusLineSpec(
        kind = when {
            problem -> StatusKind.Problem
            working -> StatusKind.Working
            status.phase == DropboxPhase.Idle && !setup -> StatusKind.Done
            else -> StatusKind.Note
        },
        icon = Icons.Outlined.Info,
        headline = StatusText(when {
            status.phase == DropboxPhase.Reconnect -> StringRes.dropbox_status_reconnect
            status.phase == DropboxPhase.FolderGone -> StringRes.dropbox_status_gone
            status.phase == DropboxPhase.TeamLimit -> StringRes.dropbox_status_team
            status.phase == DropboxPhase.Paused -> StringRes.dropbox_status_offline
            status.phase == DropboxPhase.Slow -> StringRes.sources_slow
            status.needsWrite -> StringRes.sources_failed
            working -> StringRes.sources_syncing
            setup -> StringRes.sources_not_set_up
            else -> StringRes.sources_connected
        }),
        bar = if (working) StatusBar.Running else StatusBar.None,
        fix = if (!working && (problem || setup || status.phase != DropboxPhase.Idle))
            StatusButton(StatusText(StringRes.sources_manage), Unit) else null,
    )
}

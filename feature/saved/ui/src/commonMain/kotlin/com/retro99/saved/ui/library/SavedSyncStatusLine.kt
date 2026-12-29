package com.retro99.saved.ui.library

import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.Info
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.retro99.base.ui.compose.EmberButtonStyle
import com.retro99.base.ui.compose.StatusButton
import com.retro99.base.ui.compose.StatusKind
import com.retro99.base.ui.compose.StatusLine
import com.retro99.base.ui.compose.StatusLineSpec
import com.retro99.base.ui.compose.StatusText
import com.retro99.base.ui.compose.centredMaxWidth
import com.retro99.base.ui.compose.wideContentMaxWidth
import com.retro99.saved.domain.model.SavedSyncState
import com.retro99.translations.StringRes
import resources.translations.status_sign_in
import resources.translations.saved_sync_failed
import resources.translations.saved_sync_offline
import resources.translations.saved_sync_retry
import resources.translations.saved_sync_sign_in
import resources.translations.saved_sync_sign_in_detail

/** The signed-out card: Home's sign-in card (a note with the cloud icon, drawn boxed), with Saved's own words. */
fun savedSignedOutLine(): StatusLineSpec<Unit> = StatusLineSpec(
    kind = StatusKind.Note, icon = Icons.Outlined.CloudOff,
    headline = StatusText(StringRes.saved_sync_sign_in),
    detail = listOf(StatusText(StringRes.saved_sync_sign_in_detail)),
    fix = StatusButton(StatusText(StringRes.status_sign_in), Unit),
)

/** What the top of the Saved root says about Parrot Cloud. Each state with a button gets its own action. */
@Composable
fun SavedSyncStatusLine(syncState: SavedSyncState, onSignIn: () -> Unit, onRetry: () -> Unit, wide: Boolean = false) {
    // Wide web: on the page's content column, with the search box and the list below it (QA-BUG-3201).
    val padding = if (wide) Modifier.centredMaxWidth(wideContentMaxWidth).padding(horizontal = 24.dp, vertical = 8.dp)
    else Modifier.padding(horizontal = 20.dp, vertical = 8.dp)
    when (syncState) {
        SavedSyncState.SignedOut -> StatusLine(
            savedSignedOutLine(), onAction = { onSignIn() }, modifier = padding, boxed = true,
            fixStyle = if (wide) EmberButtonStyle.Text else EmberButtonStyle.Soft, inline = wide,
        )
        SavedSyncState.Failed -> StatusLine(
            StatusLineSpec(kind = StatusKind.Problem, icon = Icons.Outlined.Info,
                headline = StatusText(StringRes.saved_sync_failed),
                fix = StatusButton(StatusText(StringRes.saved_sync_retry), Unit)),
            onAction = { onRetry() }, modifier = padding,
        )
        SavedSyncState.WaitingForNetwork -> StatusLine(
            StatusLineSpec<Unit>(kind = StatusKind.Note, icon = Icons.Outlined.Info,
                headline = StatusText(StringRes.saved_sync_offline)),
            onAction = {}, modifier = padding,
        )
        SavedSyncState.Unknown, is SavedSyncState.Synced, SavedSyncState.Syncing -> Unit
    }
}

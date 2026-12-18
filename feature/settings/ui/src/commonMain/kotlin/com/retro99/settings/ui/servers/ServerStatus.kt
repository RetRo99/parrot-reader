package com.retro99.settings.ui.servers

import com.retro99.base.ui.compose.*
import com.retro99.settings.ui.sources.*
import com.retro99.translations.StringRes
import resources.translations.*
import com.retro99.server.api.ServerAuthState
import com.retro99.server.api.ServerType
import com.retro99.settings.ui.servers.model.ServerWithStatusUiModel

/** What a server card tells the user about the connection. */
internal sealed interface ServerStatus {
    data class Connected(val account: String) : ServerStatus

    data object SignedOut : ServerStatus

    /** A sign-in attempt for this server just failed. */
    data object PasswordRejected : ServerStatus

    /** The stored session can no longer be used and could not be refreshed. */
    data object SessionExpired : ServerStatus

    /** Signed in, but the last check of the server's address got no answer. */
    data object NotReachable : ServerStatus

    /** Signed in, the last check got no answer, and the device has no network: the server may be fine. */
    data object Offline : ServerStatus

    val isProblem: Boolean
        get() = this is PasswordRejected || this is SessionExpired
}

internal fun ServerWithStatusUiModel.toStatus(loginFailed: Boolean, unreachable: Boolean = false, offline: Boolean = false): ServerStatus =
    when (authState) {
        // Signed in is what the app last knew; a server that did not answer the last check is not "Connected" (QA-BUG-0427).
        is ServerAuthState.Authenticated -> if (unreachable) (if (offline) ServerStatus.Offline else ServerStatus.NotReachable) else ServerStatus.Connected(authState.username)
        is ServerAuthState.NotAuthenticated ->
            if (loginFailed) ServerStatus.PasswordRejected else ServerStatus.SignedOut
        is ServerAuthState.TokenExpired,
        is ServerAuthState.AuthenticationFailed,
        -> ServerStatus.SessionExpired
    }

/** A card offers "Sign in again" whenever its server is not connected and signs in from here. */
internal fun ServerStatus.offersSignIn(type: ServerType): Boolean =
    type.canSignInFromServers() && this !is ServerStatus.Connected && this !is ServerStatus.NotReachable && this !is ServerStatus.Offline

/** Parrot Cloud signs in through its own account screen, so it has no sign-in action here. */
internal fun ServerType.canSignInFromServers(): Boolean =
    this == ServerType.Storyteller || this == ServerType.Audiobookshelf

internal enum class ServerSourceAction { SignIn, Retry, Cloud, Manage }

internal fun serverSourceStatusLine(status: ServerStatus, type: ServerType): StatusLineSpec<ServerSourceAction> {
    val action = when {
        status == ServerStatus.NotReachable || status == ServerStatus.Offline -> ServerSourceAction.Retry
        type == ServerType.ParrotCloud -> ServerSourceAction.Cloud
        status.offersSignIn(type) -> ServerSourceAction.SignIn
        else -> ServerSourceAction.Manage
    }
    val line = sourceStatusLine(
        when (status) {
            is ServerStatus.Connected -> SourceState.Connected
            ServerStatus.SignedOut -> SourceState.SignedOut
            ServerStatus.Offline -> SourceState.Offline
            else -> SourceState.Failed
        }, action, (status as? ServerStatus.Connected)?.account,
    )
    return line.copy(
        headline = if (status is ServerStatus.Connected) line.headline else StatusText(when (status) {
            is ServerStatus.Connected -> StringRes.sources_connected
            ServerStatus.SignedOut -> StringRes.servers_status_signed_out
            ServerStatus.PasswordRejected -> StringRes.servers_status_password_rejected
            ServerStatus.SessionExpired -> StringRes.servers_status_session_expired
            ServerStatus.NotReachable -> StringRes.servers_status_not_reachable
            ServerStatus.Offline -> StringRes.servers_status_offline
        }),
        fix = line.fix?.copy(label = StatusText(when (action) {
            ServerSourceAction.SignIn -> StringRes.servers_sign_in_again
            ServerSourceAction.Retry -> StringRes.positions_try_again
            ServerSourceAction.Cloud -> StringRes.status_sign_in
            ServerSourceAction.Manage -> StringRes.sources_manage
        })),
    )
}

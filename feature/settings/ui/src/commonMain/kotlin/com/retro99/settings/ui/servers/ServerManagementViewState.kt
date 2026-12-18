package com.retro99.settings.ui.servers

import com.retro99.settings.ui.servers.model.ServerWithStatusUiModel
import com.retro99.server.api.AuthError
import com.retro99.server.api.ServerAuthState
import com.retro99.server.api.ServerType
import com.retro99.analytics.api.ServerManagementAnalyticsEvent

data class ServerManagementOperationFailure(
    val serverId: String,
    val serverType: ServerType,
    val operation: ServerManagementAnalyticsEvent.Operation,
)

/** Removing a server kept its downloads except these books: the person cancels or removes it anyway (QA-BUG-0187). */
data class NotKeptDownloads(val serverId: String, val serverType: ServerType, val titles: List<String>)

/** A removal keeping its downloads: [done] of [total] books so far (QA-BUG-0245). */
data class KeepProgress(val done: Int, val total: Int)

data class PendingServerAddress(val serverId: String, val address: String)

data class ServerManagementViewState(
    val isLoading: Boolean = true,
    val servers: List<ServerWithStatusUiModel> = emptyList(),
    val catalogueSources: List<CatalogueSourceUiModel> = emptyList(),
    val serverListLoadFailed: Boolean = false,
    val isOperationInProgress: Boolean = false,
    val operationFailure: ServerManagementOperationFailure? = null,
    val catalogueOperationFailed: Boolean = false,
    /** An add or an address change found this entry already in Parrot: open it with a note. */
    val alreadyAddedServerId: String? = null,
    /** An address change was refused because nothing of that kind answered there; the saved address is unchanged. */
    val addressRejectedServerId: String? = null,
    /** The new address did not answer (down or slow); waiting for the person to keep it or not. */
    val addressUnreachable: PendingServerAddress? = null,
    /** Downloads a removal could not keep, waiting for "Remove anyway" or Cancel. */
    val notKeptDownloads: NotKeptDownloads? = null,
    /** "Remove anyway" could not delete some of those downloads: told once. */
    val downloadsNotDeleted: Boolean = false,
    /** Set while a removal keeps the server's downloads, which can take minutes for large books. */
    val keepProgress: KeepProgress? = null,
    /** Signed-in servers whose last check of their address got no answer (QA-BUG-0427). */
    val unreachableServerIds: Set<String> = emptySet(),
    /** The part of [unreachableServerIds] whose check failed while the device had no network. */
    val offlineServerIds: Set<String> = emptySet(),
    val syncAccountsToSignOut: List<BulkSignOutAccount> = emptyList(),
    val bulkSignOutFailed: Boolean = false,
    val signedOutAccounts: List<BulkSignOutAccount>? = null,
    val signedOutCatalogues: Boolean = false,
    val hasCatalogueAccountToSignOut: Boolean = false,
) {
    val accountsToSignOut: List<BulkSignOutAccount>
        get() = syncAccountsToSignOut + servers.mapNotNull { it.bulkSignOutAccount() }

    val canSignOutEverything: Boolean
        get() = hasCatalogueAccountToSignOut || accountsToSignOut.isNotEmpty()
}

internal val ServerWithStatusUiModel.hasAccountToSignOut: Boolean
    get() = server.type != ServerType.Local && when (val state = authState) {
        is ServerAuthState.Authenticated, is ServerAuthState.TokenExpired -> true
        is ServerAuthState.AuthenticationFailed ->
            server.type == ServerType.ParrotCloud && state.error == AuthError.TokenRefreshFailed
        is ServerAuthState.NotAuthenticated -> false
    }

internal fun ServerWithStatusUiModel.bulkSignOutAccount(): BulkSignOutAccount? =
    if (hasAccountToSignOut) {
        val identity = (authState as? ServerAuthState.Authenticated)?.username
            ?.takeIf { server.type == ServerType.ParrotCloud }
        BulkSignOutAccount(server.name, server.type, identity)
    } else null

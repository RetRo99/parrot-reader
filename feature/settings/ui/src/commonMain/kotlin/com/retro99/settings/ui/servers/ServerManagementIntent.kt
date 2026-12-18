package com.retro99.settings.ui.servers

import com.retro99.base.ui.BaseIntent
import com.retro99.auth.domain.usecase.BulkLogoutTarget
import com.retro99.server.api.ServerType

sealed interface ServerManagementIntent : BaseIntent {
    data class OnTurnOnCatalogue(val sourceId: String) : ServerManagementIntent
    data class OnRetryCatalogue(val sourceId: String) : ServerManagementIntent
    data class OnSignOutEverything(
        val confirmedAccounts: List<BulkSignOutAccount>? = null,
        val confirmedTarget: BulkLogoutTarget? = null,
    ) : ServerManagementIntent
    data class OnRecheckServer(val serverId: String) : ServerManagementIntent
    data class OnLoginClick(
        val serverId: String,
        val serverType: ServerType,
        val isRetry: Boolean = false,
    ) : ServerManagementIntent
    data class OnLogoutClick(val serverId: String, val serverType: ServerType) : ServerManagementIntent
    data class OnRemoveClick(val serverId: String, val serverType: ServerType) : ServerManagementIntent
    /** After some downloads could not be kept: remove the server anyway; those leave the shelf with it. */
    data class OnRemoveAnyway(val serverId: String, val serverType: ServerType) : ServerManagementIntent
    data object OnKeepServer : ServerManagementIntent
    data object DownloadsNotDeletedShown : ServerManagementIntent
    data class OnRenameServer(val serverId: String, val name: String) : ServerManagementIntent
    data class OnChangeAddress(val serverId: String, val baseUrl: String) : ServerManagementIntent
    data class OnChangeAccess(val serverId: String, val headers: List<com.retro99.server.api.ServerHeader>, val localAddress: String?) : ServerManagementIntent
    data object RetryFailedOperation : ServerManagementIntent
    data object DismissOperationFailure : ServerManagementIntent
    data object RetryServerListLoad : ServerManagementIntent
    data object OnAddServerClick : ServerManagementIntent
    /** Open this entry with a note that it is already in Parrot. */
    data class ShowAlreadyAddedServer(val serverId: String) : ServerManagementIntent
    data object AlreadyAddedServerShown : ServerManagementIntent
    data object AddressRejectionShown : ServerManagementIntent
    data object ConfirmUnreachableAddress : ServerManagementIntent
    data object DismissUnreachableAddress : ServerManagementIntent
}

package com.retro99.settings.ui.kosync

import com.retro99.base.ui.BaseIntent

sealed interface KosyncSettingsIntent : BaseIntent {
    data class OnAddressChanged(val text: String) : KosyncSettingsIntent
    data class OnUsernameChanged(val text: String) : KosyncSettingsIntent
    data class OnPasswordChanged(val text: String) : KosyncSettingsIntent
    data object OnSignInClicked : KosyncSettingsIntent
    data object OnCreateAccountClicked : KosyncSettingsIntent
    data object OnCreateConfirmed : KosyncSettingsIntent
    data object OnCreateDismissed : KosyncSettingsIntent

    /** The question "Use http:// anyway?": yes puts http:// in the field and runs what was waiting; no leaves everything as it was. */
    data object OnHttpAccepted : KosyncSettingsIntent
    data object OnHttpDeclined : KosyncSettingsIntent
    data object OnCheckConnectionClicked : KosyncSettingsIntent
    data class OnAutoSyncToggled(val on: Boolean) : KosyncSettingsIntent
    data object OnSignInAgainClicked : KosyncSettingsIntent
    data object OnSignInAgainCancelled : KosyncSettingsIntent
    data object OnRemoveClicked : KosyncSettingsIntent
    data object OnRemoveDismissed : KosyncSettingsIntent
    data object OnRemoveConfirmed : KosyncSettingsIntent
    data class OnSaveAccess(val headers: List<com.retro99.server.api.ServerHeader>, val localAddress: String?) : KosyncSettingsIntent
    /** Advanced on the form (no account yet) changed. */
    data class OnFormAccessChanged(val headers: List<com.retro99.server.api.ServerHeader>, val localAddress: String?) : KosyncSettingsIntent
}

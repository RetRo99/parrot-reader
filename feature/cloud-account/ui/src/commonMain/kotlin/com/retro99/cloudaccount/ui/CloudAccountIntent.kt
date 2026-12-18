package com.retro99.cloudaccount.ui

import com.retro99.base.ui.BaseIntent

sealed interface CloudAccountIntent : BaseIntent {
    data object OnBackClicked : CloudAccountIntent

    data object OnSubmitClicked : CloudAccountIntent
    data class OnEmailFocusChanged(val isFocused: Boolean) : CloudAccountIntent
    data class OnTosAcceptedChanged(val accepted: Boolean) : CloudAccountIntent
    data class OnPasswordVisibilityChanged(val isVisible: Boolean) : CloudAccountIntent

    data object OnGoogleSignInClicked : CloudAccountIntent

    data object OnForgotPasswordClicked : CloudAccountIntent
    data object OnPasswordResetSendClicked : CloudAccountIntent
    data object OnPasswordResetDismissed : CloudAccountIntent

    data object OnSwitchToSignInClicked : CloudAccountIntent

    data object OnSwitchToCreateAccountClicked : CloudAccountIntent

    data object OnSignOutClicked : CloudAccountIntent
    data object OnSignOutConfirmed : CloudAccountIntent
    data object OnSignOutSyncFirstClicked : CloudAccountIntent
    data object OnSignOutDismissed : CloudAccountIntent
    data class OnSignOutRemoveCopiesChanged(val remove: Boolean) : CloudAccountIntent

    data object OnDeleteAccountClicked : CloudAccountIntent

    data object OnDeleteAccountConfirmed : CloudAccountIntent

    data class OnDeleteAccountDismissed(val entryPoint: String) : CloudAccountIntent

    data object OnSyncClicked : CloudAccountIntent

    data class OnAutoBackupToggled(val enabled: Boolean) : CloudAccountIntent

    data class OnAutoBackupAttestationChanged(val attested: Boolean) : CloudAccountIntent

    data object OnAutoBackupConfirmed : CloudAccountIntent

    data class OnAutoBackupDismissed(val entryPoint: String) : CloudAccountIntent

    data object OnLinkConfirmed : CloudAccountIntent

    data class OnLinkDismissed(val entryPoint: String) : CloudAccountIntent
}

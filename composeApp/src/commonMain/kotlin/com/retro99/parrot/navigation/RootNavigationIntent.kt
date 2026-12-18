package com.retro99.parrot.navigation

import com.retro99.base.server.ServerType
import com.retro99.base.ui.BaseIntent

sealed interface RootNavigationIntent : BaseIntent {
    data object OnLoginSuccess : RootNavigationIntent
    data class OnServerAlreadyAdded(val serverId: String) : RootNavigationIntent
    data class OnShowServerRequestConsumed(val homeEntryId: Long) : RootNavigationIntent
    data object OnGuestModeSelected : RootNavigationIntent
    data object OnOnboardingFinished : RootNavigationIntent
    /** "Go to my library" on the last setup step: Home opens on the Library tab. */
    data object OnOnboardingOpenLibrary : RootNavigationIntent
    /** "Start reading" at the end of setup: Home opens and the book with this library id opens in the reader. */
    data class OnOnboardingStartReading(val bookId: String) : RootNavigationIntent
    data class OnOpenBookConsumed(val homeEntryId: Long) : RootNavigationIntent
    /** The screen of a source opened over setup closed: Back, or [connected]. */
    data object OnSetupSourceClosed : RootNavigationIntent
    data class OnOnboardingSourcePicked(val source: com.retro99.onboarding.domain.SetupSource) : RootNavigationIntent

    data class OnOnboardingTipRequested(val tip: String) : RootNavigationIntent
    data class OnCloudAccountRequested(val createAccount: Boolean) : RootNavigationIntent
    data object OnCloudAccountAuthenticated : RootNavigationIntent
    data object OnCloudAccountBack : RootNavigationIntent
    data object OnCloudPreparedAudioRequested : RootNavigationIntent
    data object OnPhoneFilesSelected : RootNavigationIntent
    data class OnPhoneFilesRequestConsumed(val homeEntryId: Long) : RootNavigationIntent
    data class OnHomeVisible(val entryId: Long) : RootNavigationIntent
    data class OnLoginClicked(
        val existingServerId: String? = null,
        val isRetry: Boolean = false,
        val sourceScreen: String? = null,
        val entryPoint: String? = null,
        val initialServerType: ServerType? = null,
    ) : RootNavigationIntent
    data object OnExistingServerLoginSuccess : RootNavigationIntent
    data class OnExistingServerLoginAttemptStarted(
        val serverId: String,
        val serverType: String,
        val correlationId: String,
    ) : RootNavigationIntent
    data class OnExistingServerLoginFailed(
        val serverId: String,
        val serverType: String,
        val correlationId: String,
    ) : RootNavigationIntent
    data class OnBackFromLogin(val entryPoint: String) : RootNavigationIntent
}

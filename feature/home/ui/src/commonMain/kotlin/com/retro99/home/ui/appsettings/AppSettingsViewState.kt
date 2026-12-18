package com.retro99.home.ui.appsettings

import com.retro99.base.ui.compose.ThemeMode
import com.retro99.analytics.api.AppSettingsAnalyticsEvent
import com.retro99.reader.domain.model.CurrentlyReadingDomainModel
import com.retro99.user.api.UserProfile

data class AppSettingsViewState(
    val isLoggingEnabled: Boolean = false,
    val openLastBookOnLaunch: Boolean = false,
    val showContinueReading: Boolean = true,
    /** Consent to send read text for cloud recaps; off until turned on. */
    val cloudRecapsEnabled: Boolean = false,
    val recapsAvailable: Boolean = false,
    /** The host of the AI service set up for "Ask this book"; null when none is. */
    val askService: String? = null,
    /** "Share usage data and crash reports"; null hides the switch when the platform provides none. */
    val usageDataSharing: Boolean? = null,
    val failedUsageDataTarget: Boolean? = null,
    val cloudRecapsAccess: CloudRecapsAccess = CloudRecapsAccess.Restoring,
    /** The signed-in Parrot Cloud account, shown on the Settings row; null when signed out. */
    val cloudAccountEmail: String? = null,
    val failedToggles: Map<AppSettingsAnalyticsEvent.SettingToggle, Boolean> = emptyMap(),
    val themeMode: ThemeMode = ThemeMode.Night,
    val hasCurrentlyReadingBook: Boolean = false,
    val currentBookTitle: String? = null,
    val serverNames: List<String> = emptyList(),
    val showCurrentBookClearedMessage: Boolean = false,
    val showCurrentBookClearFailedMessage: Boolean = false,
    val canRetryCurrentBookClear: Boolean = false,
    val userProfiles: List<UserProfile> = emptyList(),
    val activeProfile: UserProfile? = null,
    val showAddProfileDialog: Boolean = false,
    val selectedProfileForMenu: UserProfile? = null,
    val showDeleteProfileDialog: Boolean = false,
    val showProfileOperationFailedMessage: Boolean = false,
    val showDuplicateProfileNameError: Boolean = false,
    val isProfileOperationInProgress: Boolean = false,
) {
    val canDeleteSelectedProfile: Boolean
        get() = userProfiles.size > 1

    val cloudRecapsToggle: CloudRecapsToggle
        get() = cloudRecapsToggle(cloudRecapsEnabled, cloudRecapsAccess)
}

internal fun AppSettingsViewState.withCurrentlyReading(
    currentlyReading: CurrentlyReadingDomainModel?,
): AppSettingsViewState = copy(
    hasCurrentlyReadingBook = currentlyReading != null,
    currentBookTitle = currentlyReading?.bookTitle,
    showCurrentBookClearedMessage = showCurrentBookClearedMessage && currentlyReading == null,
)

internal fun AppSettingsViewState.withCurrentBookClearOutcome(
    succeeded: Boolean,
): AppSettingsViewState = if (succeeded) {
    copy(
        showCurrentBookClearedMessage = true,
        showCurrentBookClearFailedMessage = false,
        hasCurrentlyReadingBook = false,
        currentBookTitle = null,
        canRetryCurrentBookClear = false,
    )
} else {
    copy(
        showCurrentBookClearedMessage = false,
        showCurrentBookClearFailedMessage = true,
        canRetryCurrentBookClear = true,
    )
}

internal fun AppSettingsViewState.withToggleOutcome(setting: AppSettingsAnalyticsEvent.SettingToggle, target: Boolean, succeeded: Boolean) =
    copy(failedToggles = if (succeeded) failedToggles - setting else failedToggles + (setting to target))

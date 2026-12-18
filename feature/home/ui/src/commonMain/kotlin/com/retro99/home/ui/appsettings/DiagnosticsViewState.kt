package com.retro99.home.ui.appsettings

import com.retro99.analytics.api.AppSettingsAnalyticsEvent
import com.retro99.analytics.api.SavedLogInfo

data class DiagnosticsViewState(
    val isLoggingEnabled: Boolean = false,
    val logCrashesOnly: Boolean = false,
    val showClearLogsConfirmation: Boolean = false,
    val showLogsClearedMessage: Boolean = false,
    val showLogsClearFailedMessage: Boolean = false,
    val canRetryLogsClear: Boolean = false,
    val showNoLogsMessage: Boolean = false,
    val showLogShareFailedMessage: Boolean = false,
    val canRetryLogShare: Boolean = false,
    val savedLogs: SavedLogInfo? = null,
    val failedToReadLogs: Boolean = false,
    val failedToggles: Map<AppSettingsAnalyticsEvent.SettingToggle, Boolean> = emptyMap(),

)

internal fun DiagnosticsViewState.withLogsClearOutcome(succeeded: Boolean): DiagnosticsViewState = if (succeeded) {
    copy(
        showClearLogsConfirmation = false,
        showLogsClearedMessage = true,
        showLogsClearFailedMessage = false,
        canRetryLogsClear = false,
    )
} else {
    copy(
        showClearLogsConfirmation = false,
        showLogsClearedMessage = false,
        showLogsClearFailedMessage = true,
        canRetryLogsClear = true,
    )
}

package com.retro99.home.ui.appsettings

import com.retro99.analytics.api.Analytics
import com.retro99.analytics.api.AppSettingsAnalyticsEvent
import com.retro99.analytics.api.DiagnosticContext
import com.retro99.analytics.api.SettingChanged
import com.retro99.analytics.api.SettingScope
import kotlin.coroutines.cancellation.CancellationException
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

@OptIn(ExperimentalUuidApi::class)
internal fun executeAppSettingToggle(
    analytics: Analytics,
    setting: AppSettingsAnalyticsEvent.SettingToggle,
    isEnabled: Boolean,
    isRetry: Boolean,
    screen: String = "app_settings",
    persist: () -> Unit,
): Boolean {
    val correlationId = Uuid.random().toString()
    fun context(stage: String, outcome: String, reasonCode: String? = null) = DiagnosticContext(
        screen = screen,
        action = "toggle_setting",
        operation = setting.operation,
        stage = stage,
        outcome = outcome,
        reasonCode = reasonCode,
        correlationId = correlationId,
    )

    analytics.logBreadcrumb(context(stage = "started", outcome = "started"))

    try {
        persist()
    } catch (cancellation: CancellationException) {
        analytics.logBreadcrumb(context(stage = "terminal", outcome = "cancelled"))
        throw cancellation
    } catch (error: Exception) {
        val failureContext = context(
            stage = "terminal",
            outcome = "failed",
            reasonCode = "preference_write_failed",
        )
        analytics.logEvent(
            AppSettingsAnalyticsEvent.SettingToggleFailed(
                setting = setting,
                isEnabled = isEnabled,
                isRetry = isRetry,
            ),
        )
        analytics.logBreadcrumb(failureContext)
        analytics.logException(error, failureContext)
        return false
    }

    analytics.logEvent(
        SettingChanged(
            scope = setting.settingScope(),
            settingName = setting.settingName,
            isEnabled = isEnabled,
            isRetry = isRetry,
        ),
    )
    analytics.logBreadcrumb(context(stage = "terminal", outcome = "succeeded"))
    return true
}

/** The continue-reading card has its own scope; the logging and launch switches are app settings. */
internal fun AppSettingsAnalyticsEvent.SettingToggle.settingScope(): SettingScope = when (this) {
    AppSettingsAnalyticsEvent.SettingToggle.ShowContinueReading -> SettingScope.ContinueReading
    AppSettingsAnalyticsEvent.SettingToggle.FileLogging,
    AppSettingsAnalyticsEvent.SettingToggle.CrashOnlyLogging,
    AppSettingsAnalyticsEvent.SettingToggle.OpenLastBookOnLaunch,
    -> SettingScope.App
}

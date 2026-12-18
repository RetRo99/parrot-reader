package com.retro99.home.ui.appsettings

import com.retro99.analytics.api.Analytics
import com.retro99.analytics.api.AppSettingsAnalyticsEvent
import com.retro99.analytics.api.AppScreen
import com.retro99.analytics.api.FeatureAction
import com.retro99.analytics.api.FeatureName
import com.retro99.analytics.api.FeatureUsed
import com.retro99.analytics.api.DiagnosticContext
import com.retro99.base.ui.sharing.FileShareChoice
import kotlin.coroutines.cancellation.CancellationException
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

internal enum class LogShareOutcome {
    NoLogs,
    Opened,
    Failed,
}

/**
 * Reports [LogShareOutcome] through [onOutcome] once, as soon as it is known (for [LogShareOutcome.Opened]
 * when the chooser is up), then waits for the chooser result and records it.
 */
@OptIn(ExperimentalUuidApi::class)
internal suspend fun executeLogShare(
    analytics: Analytics,
    isRetry: Boolean,
    readLogContents: () -> String,
    shareLogs: suspend (onLaunched: () -> Unit) -> FileShareChoice,
    onOutcome: (LogShareOutcome) -> Unit,
) {
    val correlationId = Uuid.random().toString()
    fun context(stage: String, outcome: String, reasonCode: String? = null) = DiagnosticContext(
        screen = "app_settings",
        action = "share_logs",
        operation = "share_logs",
        stage = stage,
        outcome = outcome,
        reasonCode = reasonCode,
        correlationId = correlationId,
    )

    analytics.logEvent(AppSettingsAnalyticsEvent.LogShareAttempted(isRetry))
    analytics.logBreadcrumb(context(stage = "started", outcome = "started"))

    fun failed(error: Exception, reasonCode: String) {
        val failureContext = context(stage = "terminal", outcome = "failed", reasonCode = reasonCode)
        analytics.logEvent(AppSettingsAnalyticsEvent.LogShareFailed(reasonCode, isRetry))
        analytics.logBreadcrumb(failureContext)
        analytics.logException(error, failureContext)
        onOutcome(LogShareOutcome.Failed)
    }

    val contents = try {
        readLogContents()
    } catch (cancellation: CancellationException) {
        analytics.logEvent(AppSettingsAnalyticsEvent.LogShareCancelled(isRetry))
        analytics.logBreadcrumb(context(stage = "terminal", outcome = "cancelled"))
        throw cancellation
    } catch (error: Exception) {
        return failed(error, "log_read_failed")
    }
    if (contents.isEmpty()) {
        analytics.logEvent(AppSettingsAnalyticsEvent.LogShareUnavailable("no_logs", isRetry))
        analytics.logBreadcrumb(context(stage = "terminal", outcome = "unavailable", reasonCode = "no_logs"))
        return onOutcome(LogShareOutcome.NoLogs)
    }

    var launched = false
    fun markLaunched() {
        if (launched) return
        launched = true
        analytics.logEvent(FeatureUsed(FeatureName.DiagnosticsLogs, FeatureAction.Shared, AppScreen.Diagnostics))
        analytics.logBreadcrumb(context(stage = "terminal", outcome = "succeeded"))
        onOutcome(LogShareOutcome.Opened)
    }

    val choice = try {
        shareLogs(::markLaunched)
    } catch (cancellation: CancellationException) {
        // Once the chooser is up, its launch outcome is already recorded; leaving while waiting adds nothing.
        if (!launched) {
            analytics.logEvent(AppSettingsAnalyticsEvent.LogShareCancelled(isRetry))
            analytics.logBreadcrumb(context(stage = "terminal", outcome = "cancelled"))
        }
        throw cancellation
    } catch (error: Exception) {
        if (!launched) return failed(error, "share_launch_failed")
        FileShareChoice.Unknown
    }
    markLaunched()

    when (choice) {
        FileShareChoice.ClosedWithoutChoosing -> {
            analytics.logEvent(AppSettingsAnalyticsEvent.LogShareChooserDismissed(isRetry))
            analytics.logBreadcrumb(context(stage = "chooser_result", outcome = "dismissed"))
        }
        FileShareChoice.AppChosen -> {
            analytics.logEvent(AppSettingsAnalyticsEvent.LogShareAppChosen(isRetry))
            analytics.logBreadcrumb(context(stage = "chooser_result", outcome = "app_chosen"))
        }
        FileShareChoice.Unknown -> Unit
    }
}

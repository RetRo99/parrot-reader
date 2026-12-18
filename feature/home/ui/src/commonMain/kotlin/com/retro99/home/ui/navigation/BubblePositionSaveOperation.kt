package com.retro99.home.ui.navigation

import com.retro99.analytics.api.Analytics
import com.retro99.analytics.api.DiagnosticContext
import com.retro99.analytics.api.SettingChanged
import com.retro99.analytics.api.SettingScope
import kotlin.coroutines.cancellation.CancellationException
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

@OptIn(ExperimentalUuidApi::class)
internal fun executeBubblePositionSave(
    analytics: Analytics,
    side: BubbleSide,
    isRetry: Boolean,
    persist: () -> Unit,
): Boolean {
    val bubbleSide = side.name.lowercase()
    val correlationId = Uuid.random().toString()
    fun context(stage: String, outcome: String, reasonCode: String? = null) = DiagnosticContext(
        screen = "home",
        entryPoint = "floating_bubble",
        action = "move_continue_reading_bubble",
        operation = "bubble_position_save",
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
        analytics.logBreadcrumb(failureContext)
        analytics.logException(error, failureContext)
        return false
    }

    analytics.logEvent(
        SettingChanged(
            scope = SettingScope.ContinueReading,
            settingName = "continue_reading_bubble_side",
            newValue = bubbleSide,
            isRetry = isRetry,
        ),
    )
    analytics.logBreadcrumb(context(stage = "terminal", outcome = "succeeded"))
    return true
}

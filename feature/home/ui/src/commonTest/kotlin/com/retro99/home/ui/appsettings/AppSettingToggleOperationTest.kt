package com.retro99.home.ui.appsettings

import com.retro99.analytics.api.AppSettingsAnalyticsEvent
import com.retro99.analytics.testing.RecordingAnalytics
import kotlin.coroutines.cancellation.CancellationException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

class AppSettingToggleOperationTest {
    private val setting = AppSettingsAnalyticsEvent.SettingToggle.ShowContinueReading

    @Test
    fun successfulToggleEmitsOneSettingChangedAndMatchingBreadcrumbs() {
        val analytics = RecordingAnalytics()
        var persisted = false

        val succeeded = executeAppSettingToggle(
            analytics = analytics,
            setting = setting,
            isEnabled = false,
            isRetry = false,
            persist = { persisted = true },
        )

        assertTrue(succeeded)
        assertTrue(persisted)
        assertEquals(listOf("setting_changed"), analytics.events.map { it.name })
        val parameters = analytics.events.single().parameters
        assertEquals("continue_reading", parameters["setting_scope"])
        assertEquals("show_continue_reading", parameters["setting_name"])
        assertEquals(false, parameters["is_enabled"])
        assertEquals(false, parameters["is_retry"])
        assertEquals(listOf("started" to "started", "terminal" to "succeeded"), analytics.breadcrumbs.map { it.stage to it.outcome })
        assertEquals(analytics.breadcrumbs[0].correlationId, analytics.breadcrumbs[1].correlationId)
        assertEquals("show_continue_reading", analytics.breadcrumbs.first().operation)
        assertTrue(analytics.exceptions.isEmpty())
    }

    @Test
    fun loggingAndLaunchSwitchesAreAppScopedSettings() {
        val analytics = RecordingAnalytics()

        executeAppSettingToggle(
            analytics = analytics,
            setting = AppSettingsAnalyticsEvent.SettingToggle.FileLogging,
            isEnabled = true,
            isRetry = false,
            persist = {},
        )

        val parameters = analytics.events.single().parameters
        assertEquals("app", parameters["setting_scope"])
        assertEquals("file_logging", parameters["setting_name"])
        assertEquals(true, parameters["is_enabled"])
    }

    @Test
    fun failedWriteHasNoSettingChangedAndSuccessfulRetryIsClassified() {
        val analytics = RecordingAnalytics()
        val failure = IllegalStateException("private storage path")

        val firstSucceeded = executeAppSettingToggle(
            analytics = analytics,
            setting = setting,
            isEnabled = false,
            isRetry = false,
            persist = { throw failure },
        )
        val retrySucceeded = executeAppSettingToggle(
            analytics = analytics,
            setting = setting,
            isEnabled = false,
            isRetry = true,
            persist = {},
        )

        assertFalse(firstSucceeded)
        assertTrue(retrySucceeded)
        assertEquals(
            listOf("app_setting_toggle_failed", "setting_changed"),
            analytics.events.map { it.name },
        )
        assertEquals(false, analytics.events.first().parameters["is_retry"])
        assertEquals(true, analytics.events.last().parameters["is_retry"])
        assertEquals(1, analytics.exceptions.size)
        assertSame(failure, analytics.exceptions.single().first)
        val failureContext = analytics.exceptions.single().second
        assertEquals("app_settings", failureContext?.screen)
        assertEquals("toggle_setting", failureContext?.action)
        assertEquals("show_continue_reading", failureContext?.operation)
        assertEquals("failed", failureContext?.outcome)
        assertEquals("preference_write_failed", failureContext?.reasonCode)
        assertEquals(analytics.breadcrumbs[0].correlationId, analytics.breadcrumbs[1].correlationId)
        assertEquals(analytics.breadcrumbs[2].correlationId, analytics.breadcrumbs[3].correlationId)
    }

    @Test
    fun cancellationSendsNoEventAndIsNotReportedAsUnexpectedFailure() {
        val analytics = RecordingAnalytics()
        val cancellation = CancellationException("cancelled")

        val thrown = runCatching {
            executeAppSettingToggle(
                analytics = analytics,
                setting = setting,
                isEnabled = true,
                isRetry = false,
                persist = { throw cancellation },
            )
        }.exceptionOrNull()

        assertSame(cancellation, thrown)
        assertTrue(analytics.events.isEmpty())
        assertEquals("cancelled", analytics.breadcrumbs.last().outcome)
        assertTrue(analytics.exceptions.isEmpty())
    }
}

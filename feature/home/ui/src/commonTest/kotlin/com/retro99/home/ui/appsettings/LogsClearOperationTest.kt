package com.retro99.home.ui.appsettings

import com.retro99.analytics.testing.RecordingAnalytics
import kotlin.coroutines.cancellation.CancellationException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

class LogsClearOperationTest {
    @Test
    fun successfulClearEmitsOneAttemptAndFeatureUsedWithCorrelatedBreadcrumbs() {
        val analytics = RecordingAnalytics()
        var cleared = false

        val succeeded = executeLogsClear(analytics, isRetry = false) { cleared = true }

        assertTrue(succeeded)
        assertTrue(cleared)
        assertEquals(listOf("logs_clear_attempted", "feature_used"), analytics.events.map { it.name })
        assertEquals("started", analytics.events.first().parameters["outcome"])
        assertEquals("diagnostics_logs", analytics.events.last().parameters["feature_name"])
        assertEquals("cleared", analytics.events.last().parameters["action"])
        assertEquals("diagnostics", analytics.events.last().parameters["screen"])
        assertEquals(listOf("started" to "started", "terminal" to "succeeded"), analytics.breadcrumbs.map { it.stage to it.outcome })
        assertEquals(analytics.breadcrumbs.first().correlationId, analytics.breadcrumbs.last().correlationId)
        assertTrue(analytics.exceptions.isEmpty())
    }

    @Test
    fun failedClearReportsExactlyOnceAndRetryIsClassified() {
        val analytics = RecordingAnalytics()
        val failure = IllegalStateException("private storage path")

        val firstSucceeded = executeLogsClear(analytics, isRetry = false) { throw failure }
        val retrySucceeded = executeLogsClear(analytics, isRetry = true) {}

        assertFalse(firstSucceeded)
        assertTrue(retrySucceeded)
        assertEquals(
            listOf("logs_clear_attempted", "logs_clear_failed", "logs_clear_attempted", "feature_used"),
            analytics.events.map { it.name },
        )
        assertEquals(false, analytics.events[1].parameters["is_retry"])
        assertEquals(true, analytics.events[2].parameters["is_retry"])
        assertEquals("logs_clear_failed", analytics.events[1].parameters["reason_code"])
        assertEquals(1, analytics.exceptions.size)
        assertSame(failure, analytics.exceptions.single().first)
        assertEquals("clear_logs", analytics.exceptions.single().second?.action)
        assertEquals("logs_clear_failed", analytics.exceptions.single().second?.reasonCode)
        assertEquals(4, analytics.breadcrumbs.size)
        assertEquals(analytics.breadcrumbs[0].correlationId, analytics.breadcrumbs[1].correlationId)
        assertEquals(analytics.breadcrumbs[2].correlationId, analytics.breadcrumbs[3].correlationId)
    }

    @Test
    fun cancellationIsNotReportedAsUnexpectedFailure() {
        val analytics = RecordingAnalytics()
        val cancellation = CancellationException("cancelled")

        val thrown = runCatching {
            executeLogsClear(analytics, isRetry = false) { throw cancellation }
        }.exceptionOrNull()

        assertSame(cancellation, thrown)
        assertEquals(listOf("logs_clear_attempted", "logs_clear_cancelled"), analytics.events.map { it.name })
        assertEquals("cancelled", analytics.breadcrumbs.last().outcome)
        assertTrue(analytics.exceptions.isEmpty())
    }

    @Test
    fun failureStateAllowsRetryAndSuccessClearsRetryState() {
        val failed = DiagnosticsViewState().withLogsClearOutcome(succeeded = false)
        assertTrue(failed.showLogsClearFailedMessage)
        assertTrue(failed.canRetryLogsClear)
        assertFalse(failed.showLogsClearedMessage)

        val succeeded = failed.withLogsClearOutcome(succeeded = true)
        assertTrue(succeeded.showLogsClearedMessage)
        assertFalse(succeeded.showLogsClearFailedMessage)
        assertFalse(succeeded.canRetryLogsClear)
    }
}

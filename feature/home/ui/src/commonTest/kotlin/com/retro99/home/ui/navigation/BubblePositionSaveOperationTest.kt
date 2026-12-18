package com.retro99.home.ui.navigation

import com.retro99.analytics.testing.RecordingAnalytics
import kotlin.coroutines.cancellation.CancellationException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

class BubblePositionSaveOperationTest {
    @Test
    fun successfulMoveEmitsOneSettingChangedWithCorrelatedBreadcrumbs() {
        val analytics = RecordingAnalytics()
        var persisted = false

        val succeeded = executeBubblePositionSave(
            analytics = analytics,
            side = BubbleSide.END,
            isRetry = false,
            persist = { persisted = true },
        )

        assertTrue(succeeded)
        assertTrue(persisted)
        assertEquals(listOf("setting_changed"), analytics.events.map { it.name })
        val parameters = analytics.events.single().parameters
        assertEquals("continue_reading", parameters["setting_scope"])
        assertEquals("continue_reading_bubble_side", parameters["setting_name"])
        assertEquals("end", parameters["new_value"])
        assertEquals(false, parameters["is_retry"])
        assertEquals(listOf("started" to "started", "terminal" to "succeeded"), analytics.breadcrumbs.map { it.stage to it.outcome })
        assertEquals(analytics.breadcrumbs[0].correlationId, analytics.breadcrumbs[1].correlationId)
        assertEquals("bubble_position_save", analytics.breadcrumbs.first().operation)
        assertTrue(analytics.exceptions.isEmpty())
    }

    @Test
    fun failedMoveReportsOnceAndOnlyTheSavedRetryIsASettingChange() {
        val analytics = RecordingAnalytics()
        val failure = IllegalStateException("private storage path")

        val firstSucceeded = executeBubblePositionSave(
            analytics = analytics,
            side = BubbleSide.START,
            isRetry = false,
            persist = { throw failure },
        )
        val retrySucceeded = executeBubblePositionSave(
            analytics = analytics,
            side = BubbleSide.START,
            isRetry = true,
            persist = {},
        )

        assertFalse(firstSucceeded)
        assertTrue(retrySucceeded)
        assertEquals(listOf("setting_changed"), analytics.events.map { it.name })
        assertEquals("start", analytics.events.single().parameters["new_value"])
        assertEquals(true, analytics.events.single().parameters["is_retry"])
        assertEquals(1, analytics.exceptions.size)
        assertSame(failure, analytics.exceptions.single().first)
        val failureContext = analytics.exceptions.single().second
        assertEquals("home", failureContext?.screen)
        assertEquals("floating_bubble", failureContext?.entryPoint)
        assertEquals("bubble_position_save", failureContext?.operation)
        assertEquals("failed", failureContext?.outcome)
        assertEquals("preference_write_failed", failureContext?.reasonCode)
        assertEquals(analytics.breadcrumbs[0].correlationId, analytics.breadcrumbs[1].correlationId)
        assertEquals(analytics.breadcrumbs[2].correlationId, analytics.breadcrumbs[3].correlationId)
        assertFalse(analytics.breadcrumbs[0].correlationId == analytics.breadcrumbs[2].correlationId)
    }

    @Test
    fun cancellationSendsNoEventAndIsNotReportedAsUnexpectedFailure() {
        val analytics = RecordingAnalytics()
        val cancellation = CancellationException("cancelled")

        val thrown = runCatching {
            executeBubblePositionSave(
                analytics = analytics,
                side = BubbleSide.END,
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

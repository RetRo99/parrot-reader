package com.retro99.parrot.navigation

import com.retro99.analytics.testing.RecordingAnalytics
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RootLoginBackTelemetryTest {
    @Test
    fun appliedLoginBackLeavesCorrelatedBreadcrumbsAndNoEvents() {
        val analytics = RecordingAnalytics()
        val context = RootLoginBackContext(
            sourceScreen = "login",
            destinationScreen = "server_management",
            entryPoint = "system_back",
            correlationId = "qa-correlation",
        )

        logRootLoginBackAttempt(analytics, context)
        logRootLoginBackCompleted(analytics, context, applied = true)

        // screen_view reports the page Back shows; the Back itself leaves only breadcrumbs.
        assertTrue(analytics.events.isEmpty())
        assertEquals("login", analytics.breadcrumbs.first().sourceScreen)
        assertEquals("server_management", analytics.breadcrumbs.first().destinationScreen)
        assertEquals("system_back", analytics.breadcrumbs.first().entryPoint)
        assertEquals(
            listOf("navigation" to "started", "terminal" to "succeeded"),
            analytics.breadcrumbs.map { it.stage to it.outcome },
        )
        assertTrue(analytics.breadcrumbs.all { it.operation == "navigation_back" })
        assertTrue(analytics.breadcrumbs.all { it.correlationId == context.correlationId })
        assertTrue(analytics.exceptions.isEmpty())
    }

    @Test
    fun unappliedLoginBackReportsOneFailureAtTheRootBoundary() {
        val analytics = RecordingAnalytics()
        val context = RootLoginBackContext(
            sourceScreen = "login",
            destinationScreen = "server_management",
            entryPoint = "toolbar_back",
            correlationId = "qa-correlation",
        )

        logRootLoginBackAttempt(analytics, context)
        logRootLoginBackCompleted(analytics, context, applied = false)

        assertTrue(analytics.events.isEmpty())
        assertEquals(1, analytics.exceptions.size)
        assertEquals("back_navigation_not_applied", analytics.exceptions.single().second.reasonCode)
        assertEquals("terminal", analytics.breadcrumbs.last().stage)
        assertEquals("failed", analytics.breadcrumbs.last().outcome)
    }
}

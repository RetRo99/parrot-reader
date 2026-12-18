package com.retro99.base.result

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AppErrorReportingTest {
    @Test
    fun reasonCodesStayTheAnalyticsValues() {
        val e = Exception("x")
        assertEquals(
            listOf("timeout", "connectivity", "network_error", "api_error", "database_error", "unknown_error", "cancelled", "auth_error", "not_found"),
            listOf(
                AppError.NetworkError(e, isTimeout = true), AppError.NetworkError(e, isConnectivity = true), AppError.NetworkError(e),
                AppError.ApiError(500), AppError.DatabaseError(e), AppError.UnknownError(e),
                AppError.AuthError(message = "c", isCancellation = true), AppError.AuthError(message = "a"), AppError.NotFoundError("n"),
            ).map { it.reasonCode() },
        )
    }

    @Test
    fun authenticationFailuresAreHandledOutcomesNotUnexpectedExceptions() {
        assertFalse(AppError.AuthError(message = "Authentication required").shouldReportException)
        assertFalse(
            AppError.AuthError(
                message = "Authentication cancelled",
                isCancellation = true,
            ).shouldReportException,
        )
    }

    @Test
    fun unexpectedErrorsRemainEligibleForExceptionReporting() {
        assertTrue(AppError.UnknownError(IllegalStateException()).shouldReportException)
        assertTrue(AppError.DatabaseError(IllegalStateException()).shouldReportException)
        assertTrue(AppError.NetworkError(IllegalStateException(), isExpectedFailure = false).shouldReportException)
    }

    @Test
    fun expectedHttpAndConnectivityFailuresRemainNonFatalOutcomes() {
        assertFalse(AppError.ApiError(code = 401).shouldReportException)
        assertFalse(AppError.ApiError(code = 500).shouldReportException)
        assertFalse(AppError.NetworkError(IllegalStateException(), isConnectivity = true).shouldReportException)
    }
}

package com.retro99.home.ui.appsettings

import com.retro99.analytics.api.Analytics
import com.retro99.analytics.testing.RecordingAnalytics
import com.retro99.base.ui.sharing.FileShareChoice
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

class LogShareOperationTest {
    @Test
    fun emptyLogsAreUnavailableWithoutExceptionOrShareLaunch() = runTest {
        val analytics = RecordingAnalytics()
        var launched = false

        val outcome = runLogShare(
            analytics = analytics,
            isRetry = false,
            readLogContents = { "" },
            shareLogs = { onLaunched -> launched = true; onLaunched(); FileShareChoice.Unknown },
        )

        assertEquals(LogShareOutcome.NoLogs, outcome)
        assertFalse(launched)
        assertEquals(listOf("log_share_attempted", "log_share_unavailable"), analytics.events.map { it.name })
        assertEquals("no_logs", analytics.events.last().parameters["reason_code"])
        assertEquals(listOf("started" to "started", "terminal" to "unavailable"), analytics.breadcrumbs.map { it.stage to it.outcome })
        assertEquals(analytics.breadcrumbs.first().correlationId, analytics.breadcrumbs.last().correlationId)
        assertTrue(analytics.exceptions.isEmpty())
    }

    @Test
    fun successfulShareReportsChooserLaunchRatherThanFileDelivery() = runTest {
        val analytics = RecordingAnalytics()
        var launched = false

        val outcome = runLogShare(
            analytics = analytics,
            isRetry = true,
            readLogContents = { "non-empty diagnostic log" },
            shareLogs = { onLaunched -> launched = true; onLaunched(); FileShareChoice.Unknown },
        )

        assertEquals(LogShareOutcome.Opened, outcome)
        assertTrue(launched)
        assertEquals(listOf("log_share_attempted", "feature_used"), analytics.events.map { it.name })
        assertEquals(true, analytics.events.first().parameters["is_retry"])
        assertEquals("diagnostics_logs", analytics.events.last().parameters["feature_name"])
        assertEquals("shared", analytics.events.last().parameters["action"])
        assertEquals("diagnostics", analytics.events.last().parameters["screen"])
        assertEquals(listOf("started" to "started", "terminal" to "succeeded"), analytics.breadcrumbs.map { it.stage to it.outcome })
        assertEquals(analytics.breadcrumbs.first().correlationId, analytics.breadcrumbs.last().correlationId)
        assertTrue(analytics.exceptions.isEmpty())
    }

    @Test
    fun readFailureIsReportedOnceWithBoundedContext() = runTest {
        val analytics = RecordingAnalytics()
        val failure = IllegalStateException("private file path must not enter context")
        var launched = false

        val outcome = runLogShare(
            analytics = analytics,
            isRetry = false,
            readLogContents = { throw failure },
            shareLogs = { onLaunched -> launched = true; onLaunched(); FileShareChoice.Unknown },
        )

        assertEquals(LogShareOutcome.Failed, outcome)
        assertFalse(launched)
        assertEquals(listOf("log_share_attempted", "log_share_failed"), analytics.events.map { it.name })
        assertEquals("log_read_failed", analytics.events.last().parameters["reason_code"])
        assertEquals("failed", analytics.breadcrumbs.last().outcome)
        assertEquals("log_read_failed", analytics.breadcrumbs.last().reasonCode)
        assertEquals(1, analytics.exceptions.size)
        assertSame(failure, analytics.exceptions.single().first)
        assertEquals(analytics.breadcrumbs.last(), analytics.exceptions.single().second)
    }

    @Test
    fun chooserLaunchFailureIsReportedOnceAndRetryIsClassified() = runTest {
        val analytics = RecordingAnalytics()
        val failure = IllegalStateException("platform chooser unavailable")

        val outcome = runLogShare(
            analytics = analytics,
            isRetry = true,
            readLogContents = { "non-empty diagnostic log" },
            shareLogs = { throw failure },
        )

        assertEquals(LogShareOutcome.Failed, outcome)
        assertEquals(listOf("log_share_attempted", "log_share_failed"), analytics.events.map { it.name })
        assertEquals(true, analytics.events.first().parameters["is_retry"])
        assertEquals("share_launch_failed", analytics.events.last().parameters["reason_code"])
        assertEquals("share_launch_failed", analytics.breadcrumbs.last().reasonCode)
        assertEquals(1, analytics.exceptions.size)
        assertSame(failure, analytics.exceptions.single().first)
    }

    @Test
    fun cancellationIsNotReportedAsUnexpectedFailure() = runTest {
        val analytics = RecordingAnalytics()
        val cancellation = CancellationException("cancelled")

        assertFailsWith<CancellationException> {
            runLogShare(
                analytics = analytics,
                isRetry = false,
                readLogContents = { "non-empty diagnostic log" },
                shareLogs = { throw cancellation },
            )
        }

        assertEquals(listOf("log_share_attempted", "log_share_cancelled"), analytics.events.map { it.name })
        assertEquals("cancelled", analytics.breadcrumbs.last().outcome)
        assertTrue(analytics.exceptions.isEmpty())
    }

    @Test
    fun closingTheChooserWithoutChoosingIsRecordedWithoutException() = runTest {
        val analytics = RecordingAnalytics()

        val outcome = runLogShare(
            analytics = analytics,
            isRetry = false,
            readLogContents = { "non-empty diagnostic log" },
            shareLogs = { onLaunched -> onLaunched(); FileShareChoice.ClosedWithoutChoosing },
        )

        assertEquals(LogShareOutcome.Opened, outcome)
        assertEquals(
            listOf("log_share_attempted", "feature_used", "log_share_chooser_dismissed"),
            analytics.events.map { it.name },
        )
        assertEquals("dismissed", analytics.events.last().parameters["outcome"])
        assertEquals("chooser_result" to "dismissed", analytics.breadcrumbs.last().let { it.stage to it.outcome })
        assertEquals(1, analytics.breadcrumbs.map { it.correlationId }.distinct().size)
        assertTrue(analytics.exceptions.isEmpty())
    }

    @Test
    fun choosingAnAppIsRecordedWithoutRecipientOrDeliveryClaim() = runTest {
        val analytics = RecordingAnalytics()

        runLogShare(
            analytics = analytics,
            isRetry = true,
            readLogContents = { "non-empty diagnostic log" },
            shareLogs = { onLaunched -> onLaunched(); FileShareChoice.AppChosen },
        )

        assertEquals(
            listOf("log_share_attempted", "feature_used", "log_share_app_chosen"),
            analytics.events.map { it.name },
        )
        val chosen = analytics.events.last().parameters
        assertEquals("app_chosen", chosen["outcome"])
        assertEquals(true, chosen["is_retry"])
        assertEquals(setOf("screen", "action", "operation", "stage", "outcome", "is_retry"), chosen.keys)
        assertEquals("chooser_result" to "app_chosen", analytics.breadcrumbs.last().let { it.stage to it.outcome })
        assertTrue(analytics.exceptions.isEmpty())
    }

    @Test
    fun unknownChooserResultRecordsNothingNew() = runTest {
        val analytics = RecordingAnalytics()

        runLogShare(
            analytics = analytics,
            isRetry = false,
            readLogContents = { "non-empty diagnostic log" },
            shareLogs = { onLaunched -> onLaunched(); FileShareChoice.Unknown },
        )

        assertEquals(listOf("log_share_attempted", "feature_used"), analytics.events.map { it.name })
        assertEquals(listOf("started", "terminal"), analytics.breadcrumbs.map { it.stage })
        assertTrue(analytics.exceptions.isEmpty())
    }

    @Test
    fun screenIsToldTheChooserOpenedBeforeTheChoiceArrives() = runTest {
        val analytics = RecordingAnalytics()
        val choice = CompletableDeferred<FileShareChoice>()
        val outcomes = mutableListOf<LogShareOutcome>()

        val share = async {
            executeLogShare(
                analytics = analytics,
                isRetry = false,
                readLogContents = { "non-empty diagnostic log" },
                shareLogs = { onLaunched -> onLaunched(); choice.await() },
                onOutcome = { outcomes += it },
            )
        }
        runCurrent()
        assertEquals(listOf(LogShareOutcome.Opened), outcomes)
        assertEquals("feature_used", analytics.events.last().name)

        choice.complete(FileShareChoice.ClosedWithoutChoosing)
        share.await()
        assertEquals(listOf(LogShareOutcome.Opened), outcomes)
        assertEquals("log_share_chooser_dismissed", analytics.events.last().name)
    }

    @Test
    fun cancellationWhileWaitingForTheChoiceRecordsNothingNew() = runTest {
        val analytics = RecordingAnalytics()
        val outcomes = mutableListOf<LogShareOutcome>()

        val share = async(start = CoroutineStart.UNDISPATCHED) {
            executeLogShare(
                analytics = analytics,
                isRetry = false,
                readLogContents = { "non-empty diagnostic log" },
                shareLogs = { onLaunched -> onLaunched(); CompletableDeferred<FileShareChoice>().await() },
                onOutcome = { outcomes += it },
            )
        }
        share.cancel()
        assertFailsWith<CancellationException> { share.await() }

        assertEquals(listOf(LogShareOutcome.Opened), outcomes)
        assertEquals(listOf("log_share_attempted", "feature_used"), analytics.events.map { it.name })
        assertTrue(analytics.exceptions.isEmpty())
    }
}

private suspend fun runLogShare(
    analytics: Analytics,
    isRetry: Boolean,
    readLogContents: () -> String,
    shareLogs: suspend (onLaunched: () -> Unit) -> FileShareChoice,
): LogShareOutcome {
    val outcomes = mutableListOf<LogShareOutcome>()
    executeLogShare(analytics, isRetry, readLogContents, shareLogs, onOutcome = { outcomes += it })
    return outcomes.single()
}

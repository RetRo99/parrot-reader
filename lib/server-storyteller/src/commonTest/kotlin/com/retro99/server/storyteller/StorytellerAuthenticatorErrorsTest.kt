package com.retro99.server.storyteller

import com.retro99.analytics.api.Analytics
import com.retro99.analytics.api.AnalyticsEvent
import com.retro99.analytics.api.AuthAnalyticsEvent
import com.github.michaelbull.result.getError
import com.retro99.base.result.AppError
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import com.retro99.server.api.ServerProbeOutcome
import kotlinx.coroutines.test.runTest
import kotlinx.io.IOException
import kotlin.coroutines.cancellation.CancellationException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs

class StorytellerAuthenticatorErrorsTest {
    private object NoAnalytics : Analytics {
        @Deprecated("test", level = DeprecationLevel.HIDDEN)
        override fun logException(throwable: Throwable, message: String?) = Unit
        override fun logEvent(event: AnalyticsEvent) = Unit
        override fun setUserId(userId: String?) = Unit
    }

    private fun failingWith(error: Throwable) = StorytellerAuthenticator(HttpClient(MockEngine { throw error }), NoAnalytics)

    @Test
    fun plainIoFailureOnSignInIsANetworkError() = runTest {
        val result = failingWith(IOException("stream closed")).login("http://storyteller.test", "u", "p")
        assertIs<AppError.NetworkError>(result.getError())
    }

    @Test
    fun cancelledServerCheckStaysCancelled() = runTest {
        assertFailsWith<CancellationException> {
            failingWith(CancellationException("left the screen")).validateServer("http://storyteller.test")
        }
    }

    // A server that is off, on the web: the web engine (Platform.wasmJs.kt) rethrows Ktor's
    // "Fail to fetch" as an IOException carrying the browser notice's words.
    @Test
    fun browserFetchFailureOnServerCheckIsUnreachable() = runTest {
        assertEquals(ServerProbeOutcome.Unreachable, failingWith(IOException("Parrot could not reach this server from your browser.", Error("Fail to fetch"))).probe("http://storyteller.test"))
    }

    @Test
    fun reachableServerOfAnotherKindIsAMismatch() = runTest {
        assertEquals(ServerProbeOutcome.Mismatch, StorytellerAuthenticator(HttpClient(MockEngine { respond("<html>not storyteller</html>") }), NoAnalytics).probe("http://storyteller.test"))
    }

    /** A release build renames this class; the event must say what went wrong in words that do not change. */
    private class SomeInternalFailure : Exception("boom")

    @Test
    fun oauthStepFailureNamesTheKindOfFailureNotTheClass() = runTest {
        val events = mutableListOf<AnalyticsEvent>()
        val recording = object : Analytics {
            @Deprecated("test", level = DeprecationLevel.HIDDEN)
            override fun logException(throwable: Throwable, message: String?) = Unit
            override fun logEvent(event: AnalyticsEvent) { events += event }
            override fun setUserId(userId: String?) = Unit
        }
        val authenticator = StorytellerAuthenticator(HttpClient(MockEngine { throw SomeInternalFailure() }), recording)

        authenticator.loginWithAppToken("http://storyteller.test", "token")

        val failed = events.filterIsInstance<AuthAnalyticsEvent.OAuthLoginStepFailed>().single()
        assertEquals("unknown", failed.errorType)
    }
}

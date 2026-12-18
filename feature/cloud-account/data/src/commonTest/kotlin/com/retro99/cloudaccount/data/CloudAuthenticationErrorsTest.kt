package com.retro99.cloudaccount.data

import com.retro99.cloud.implementation.CloudOAuthException
import com.retro99.cloudaccount.domain.CloudAccountException
import com.retro99.cloudaccount.domain.OAuthFailureReason
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertSame
import kotlin.test.assertFailsWith
import kotlin.time.Duration.Companion.seconds

class CloudAuthenticationErrorsTest {
    @Test
    fun `backend authentication codes target the right field`() {
        val error = Exception("backend response")
        assertIs<CloudAccountException.InvalidCredentials>(classifyAuthenticationResponse("invalid_credentials", error))
        assertIs<CloudAccountException.WeakPassword>(classifyAuthenticationResponse("weak_password", error))
        assertIs<CloudAccountException.EmailAlreadyRegistered>(classifyAuthenticationResponse("email_exists", error))
        assertSame(error, classifyAuthenticationResponse("unexpected", error))
    }

    @Test
    fun `a sign-up the server refuses is told it is closed`() {
        val error = Exception("backend response")
        assertIs<CloudAccountException.SignUpClosed>(classifyAuthenticationResponse("signup_disabled", error))
    }

    @Test
    fun `a 500 while signing up is told as closed only when the server says sign-up is closed`() = runTest {
        val error = Exception("Unknown Error")
        assertIs<CloudAccountException.SignUpClosed>(signUpRefusal(500, error) { true })
        // Open (or no answer): an ordinary failure, kept as it is so it shows Try again.
        assertSame(error, signUpRefusal(500, error) { false })
        assertSame(error, signUpRefusal(503, error) { false })
    }

    @Test
    fun `a refusal that is not a server error never asks whether sign-up is closed`() = runTest {
        val error = Exception("Bad request")
        var asked = false
        assertSame(error, signUpRefusal(400, error) { asked = true; true })
        assertSame(error, signUpRefusal(429, error) { asked = true; true })
        assertEquals(false, asked)
    }

    @Test
    fun `a refused new Google account is told as closed when the server says so`() = runTest {
        val closed = googleFailure(CloudOAuthException.Reason.NewAccountRefused) { true }
        assertIs<CloudAccountException.SignUpClosed>(closed)
        val other = googleFailure(CloudOAuthException.Reason.NewAccountRefused) { false }
        assertEquals(OAuthFailureReason.ProviderFailure, assertIs<CloudAccountException.OAuthFailure>(other).reason)
    }

    @Test
    fun `any other Google failure keeps its answer and never asks whether sign-up is closed`() = runTest {
        var asked = false
        val provider = googleFailure(CloudOAuthException.Reason.ProviderFailure) { asked = true; true }
        assertEquals(OAuthFailureReason.ProviderFailure, assertIs<CloudAccountException.OAuthFailure>(provider).reason)
        assertIs<CloudAccountException.OAuthCancelled>(googleFailure(CloudOAuthException.Reason.Cancelled) { asked = true; true })
        val timedOut = googleFailure(CloudOAuthException.Reason.TimedOut) { asked = true; true }
        assertEquals(OAuthFailureReason.TimedOut, assertIs<CloudAccountException.OAuthFailure>(timedOut).reason)
        assertEquals(false, asked)
    }

    @Test
    fun `a status check that answers false is closed and one that is late or fails is not`() = runTest {
        assertEquals(true, askSignUpClosed(5.seconds) { false })
        assertEquals(false, askSignUpClosed(5.seconds) { true })
        assertEquals(false, askSignUpClosed(5.seconds) { null })
        assertEquals(false, askSignUpClosed(5.seconds) { throw IllegalStateException("offline") })
        // Too slow: no answer in time is not closed, so the ordinary error with Try again shows.
        assertEquals(false, askSignUpClosed(5.seconds) { delay(60.seconds); false })
    }

    @Test
    fun `only an answer of false from the server means sign-up is closed`() {
        assertEquals(true, isSignUpClosedAnswer(false))
        assertEquals(false, isSignUpClosedAnswer(true))
        assertEquals(false, isSignUpClosedAnswer(null))
    }

    @Test
    fun `the error code is read from an auth answer`() {
        assertEquals("weak_password", authErrorCode("""{"code":422,"error_code":"weak_password","msg":"Password is too short"}"""))
        assertEquals(null, authErrorCode("not json"))
        assertEquals(null, authErrorCode("""{"msg":"no code"}"""))
    }

    @Test
    fun `offline and timeout failures get a recoverable message`() {
        assertIs<CloudAccountException.NetworkUnavailable>(classifyAuthenticationError(Exception("Unable to resolve host")))
        assertIs<CloudAccountException.NetworkUnavailable>(classifyAuthenticationError(Exception("request timed out")))
        assertIs<CloudAccountException.NetworkUnavailable>(classifyAuthenticationError(Exception("HttpClient failed", Exception("Network is unreachable"))))
    }

    @Test
    fun `a browser or iPhone with no connection gets the recoverable message`() {
        listOf(
            "TypeError: Load failed",
            "TypeError: NetworkError when attempting to fetch resource.",
            "Error Domain=NSURLErrorDomain Code=-1009 \"The Internet connection appears to be offline.\"",
            "Error Domain=NSURLErrorDomain Code=-1004 \"Could not connect to the server.\"",
        ).forEach { message ->
            assertIs<CloudAccountException.NetworkUnavailable>(classifyAuthenticationError(Exception("HttpRequestException", Exception(message))), message)
        }
    }

    @Test
    fun `unknown errors are preserved for existing reporting`() {
        val error = IllegalStateException("Unexpected server state")
        assertSame(error, classifyAuthenticationError(error))
    }

    @Test
    fun `cancellation is never converted into an authentication error`() = runTest {
        assertFailsWith<CancellationException> {
            withAuthenticationErrors<Unit> { throw CancellationException("cancelled") }
        }
    }
}

package com.retro99.server.dropbox

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DropboxOAuthCallbackRegistryTest {
    private val registry = DropboxOAuthCallbackRegistry()

    // A supervisor parent, so a sign-in that fails is reported by await() and does not cancel the test.
    private fun TestScope.pending(state: String = "S1", timeoutMs: Long = 300_000) =
        CoroutineScope(coroutineContext + SupervisorJob())
            .async(start = CoroutineStart.UNDISPATCHED) { registry.awaitCode(state, timeoutMs) {} }

    @Test
    fun `matching state delivers the code`() = runTest {
        val code = pending()
        assertTrue(registry.handleRedirect("parrot://dropbox/callback?code=abc%2B1&state=S1"))
        assertEquals("abc+1", code.await())
    }

    @Test
    fun `a callback with another state is ignored and the sign-in goes on`() = runTest {
        val code = pending()
        assertTrue(registry.handleRedirect("parrot://dropbox/callback?code=old&state=OTHER"))
        assertTrue(registry.handleRedirect("parrot://dropbox/callback?error=access_denied&state=OTHER"))
        assertTrue(registry.handleRedirect("parrot://dropbox/callback?code=nostate"))
        assertTrue(code.isActive)
        assertTrue(registry.handleRedirect("parrot://dropbox/callback?code=good&state=S1"))
        assertEquals("good", code.await())
    }

    @Test
    fun `access denied is a cancel`() = runTest {
        val code = pending()
        registry.handleRedirect("parrot://dropbox/callback?error=access_denied&state=S1")
        assertEquals(DropboxOAuthException.Reason.Cancelled, assertFailsWith<DropboxOAuthException> { code.await() }.reason)
    }

    @Test
    fun `other provider error is a failure with no provider text`() = runTest {
        val code = pending()
        registry.handleRedirect("parrot://dropbox/callback?error=server_error&error_description=SECRET&state=S1")
        val error = assertFailsWith<DropboxOAuthException> { code.await() }
        assertEquals(DropboxOAuthException.Reason.ProviderFailure, error.reason)
        assertFalse(error.toString().contains("SECRET"))
    }

    @Test
    fun `cancel pending cancels`() = runTest {
        val code = pending()
        assertTrue(registry.cancelPending())
        assertEquals(DropboxOAuthException.Reason.Cancelled, assertFailsWith<DropboxOAuthException> { code.await() }.reason)
    }

    @Test
    fun `a late or repeated callback is consumed and does nothing`() = runTest {
        assertTrue(registry.handleRedirect("parrot://dropbox/callback?code=abc&state=S1"))
        val code = pending()
        registry.handleRedirect("parrot://dropbox/callback?code=first&state=S1")
        registry.handleRedirect("parrot://dropbox/callback?code=second&state=S1")
        assertEquals("first", code.await())
    }

    @Test
    fun `other addresses are not handled`() {
        assertFalse(registry.handleRedirect("parrot://auth/callback?code=abc&state=S1"))
        assertFalse(registry.handleRedirect("storyteller://oauth?code=abc"))
        assertFalse(registry.handleRedirect("parrot://dropboxx/callback?code=abc"))
    }

    @Test
    fun `the db scheme form is handled too`() = runTest {
        val code = pending()
        assertTrue(registry.handleRedirect("db-test-app-key://1/connect?code=zz&state=S1"))
        assertEquals("zz", code.await())
    }

    @Test
    fun `a second sign-in while one is pending is refused`() = runTest {
        val first = pending()
        assertFailsWith<IllegalStateException> { registry.awaitCode("S2") {} }
        registry.cancelPending()
        runCatching { first.await() }
    }

    @Test
    fun `an unanswered sign-in times out`() = runTest {
        val code = pending(timeoutMs = 1_000)
        assertEquals(DropboxOAuthException.Reason.TimedOut, assertFailsWith<DropboxOAuthException> { code.await() }.reason)
    }

    @Test
    fun `a callback with a code and nothing pending is recorded as a lost sign-in`() {
        assertTrue(registry.handleRedirect("parrot://dropbox/callback?code=abc&state=S1"))
        assertTrue(registry.lostSignIn.value)
    }

    @Test
    fun `a callback with no code and nothing pending stays silent`() {
        assertTrue(registry.handleRedirect("parrot://dropbox/callback?error=access_denied&state=S1"))
        assertTrue(registry.handleRedirect("parrot://dropbox/callback"))
        assertFalse(registry.lostSignIn.value)
    }

    @Test
    fun `a stray callback while a sign-in waits is not recorded`() = runTest {
        val code = pending()
        assertTrue(registry.handleRedirect("parrot://dropbox/callback?code=old&state=OTHER"))
        assertFalse(registry.lostSignIn.value)
        registry.handleRedirect("parrot://dropbox/callback?code=good&state=S1")
        code.await()
        assertFalse(registry.lostSignIn.value)
    }

    @Test
    fun `a replayed callback is not a new lost sign-in`() {
        assertTrue(registry.handleRedirect("parrot://dropbox/callback?code=abc&state=S1", replayed = true))
        assertFalse(registry.lostSignIn.value)
    }

    @Test
    fun `a lost sign-in is taken once`() {
        registry.handleRedirect("parrot://dropbox/callback?code=abc&state=S1")
        assertTrue(registry.takeLostSignIn())
        assertFalse(registry.takeLostSignIn())
        assertFalse(registry.lostSignIn.value)
    }
}

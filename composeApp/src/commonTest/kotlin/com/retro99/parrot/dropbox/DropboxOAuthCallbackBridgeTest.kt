package com.retro99.parrot.dropbox

import com.retro99.parrot.DropboxOAuthCallbackBridge
import com.retro99.server.dropbox.DropboxOAuthCallbackRegistry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DropboxOAuthCallbackBridgeTest {

    @Test
    fun `a Dropbox callback with nothing pending is handled so the reader never sees it`() {
        assertTrue(DropboxOAuthCallbackBridge.handleRedirect("parrot://dropbox/callback?error=access_denied&state=wrong"))
    }

    @Test
    fun `the reader link and Cloud callback are not Dropbox's`() {
        assertFalse(DropboxOAuthCallbackBridge.handleRedirect("parrot://reader?bookId=1"))
        assertFalse(DropboxOAuthCallbackBridge.handleRedirect("parrot://auth/callback?code=x"))
    }

    @Test
    fun `a wrong state leaves the waiting sign-in waiting and the right one completes it`() = runBlocking {
        val registry = DropboxOAuthCallbackRegistry.shared
        val opened = CompletableDeferred<Unit>()
        val code = async { registry.awaitCode("right", 5_000) { opened.complete(Unit) } }
        opened.await()
        assertTrue(DropboxOAuthCallbackBridge.handleRedirect("parrot://dropbox/callback?error=access_denied&state=wrong"))
        yield()
        assertFalse(code.isCompleted)
        assertTrue(DropboxOAuthCallbackBridge.handleRedirect("parrot://dropbox/callback?code=abc&state=right"))
        assertEquals("abc", code.await())
    }

    @Test
    fun `a callback with a code and nothing pending reaches the lost sign-in notice`() {
        val registry = DropboxOAuthCallbackRegistry.shared
        registry.takeLostSignIn()
        assertTrue(DropboxOAuthCallbackBridge.handleRedirect("parrot://dropbox/callback?code=abc&state=gone"))
        assertTrue(registry.takeLostSignIn())
    }
}

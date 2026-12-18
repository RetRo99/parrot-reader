package com.retro99.server.dropbox

import io.ktor.http.Url
import io.ktor.http.parseQueryString
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The web's sign-in pieces (docs/web-dropbox-signin-plan.md): return address, relay, network rule. */
class DropboxWebSignInTest {
    private val web = "http://localhost:8771/dropbox-callback.html"

    @Test
    fun `the phones keep today's return address`() {
        assertEquals("parrot://dropbox/callback", DropboxConfiguration(TEST_KEY).redirectUri)
        val q = parseQueryString(Url(DropboxOAuth(DropboxConfiguration(TEST_KEY), FakeDropbox { _, _ -> json("{}") }.client).beginAuthorization().url).encodedQuery)
        assertEquals("parrot://dropbox/callback", q["redirect_uri"])
    }

    @Test
    fun `the configured return address is sent to authorize and to the code exchange`() = runTest {
        val fake = FakeDropbox { _, _ -> json(TOKEN_JSON) }
        val oauth = DropboxOAuth(DropboxConfiguration(TEST_KEY, web), fake.client)
        val q = parseQueryString(Url(oauth.beginAuthorization().url).encodedQuery)
        assertEquals(web, q["redirect_uri"])
        oauth.exchangeCode("C1", "V1")
        assertEquals(web, parseQueryString(fake.bodies.single())["redirect_uri"])
    }

    @Test
    fun `the relayed web return delivers the code`() = runTest {
        val registry = DropboxOAuthCallbackRegistry()
        val code = CoroutineScope(coroutineContext + SupervisorJob())
            .async(start = CoroutineStart.UNDISPATCHED) { registry.awaitCode("S1", 300_000) {} }
        assertTrue(registry.handleWebRedirect("$web?code=abc%2B1&state=S1", web))
        assertEquals("abc+1", code.await())
    }

    @Test
    fun `only the exact configured address is a web return`() {
        val registry = DropboxOAuthCallbackRegistry()
        assertFalse(registry.handleWebRedirect("http://localhost:8771/other.html?code=x&state=S1", web))
        assertFalse(registry.handleWebRedirect("http://localhost:8772/dropbox-callback.html?code=x&state=S1", web))
        assertFalse(registry.handleWebRedirect("$web?code=x&state=S1", ""))
        assertFalse(registry.lostSignIn.value)
    }

    @Test
    fun `a relayed web return in a tab with no sign-in waiting is ignored`() {
        val registry = DropboxOAuthCallbackRegistry()
        assertTrue(registry.handleWebRedirect("$web?code=x&state=S1", web))
        assertFalse(registry.lostSignIn.value)
    }

    @Test
    fun `the browser network rule`() {
        assertTrue(browserConnectionUnmetered(onLine = true, saveData = null, type = null, effectiveType = null))
        assertTrue(browserConnectionUnmetered(onLine = true, saveData = false, type = "wifi", effectiveType = "4g"))
        assertFalse(browserConnectionUnmetered(onLine = false, saveData = null, type = null, effectiveType = null))
        assertFalse(browserConnectionUnmetered(onLine = true, saveData = true, type = "wifi", effectiveType = "4g"))
        assertFalse(browserConnectionUnmetered(onLine = true, saveData = false, type = "cellular", effectiveType = "4g"))
        for (slow in listOf("slow-2g", "2g", "3g")) {
            assertFalse(browserConnectionUnmetered(onLine = true, saveData = false, type = "wifi", effectiveType = slow), slow)
        }
    }
}

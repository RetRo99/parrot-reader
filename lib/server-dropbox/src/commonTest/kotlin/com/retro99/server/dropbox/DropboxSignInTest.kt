package com.retro99.server.dropbox

import io.ktor.http.HttpStatusCode
import io.ktor.http.Url
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** What a Dropbox sign-in turns into, state by state of the design's "What Parrot asks". */
class DropboxSignInTest {
    private fun fake(status: HttpStatusCode = HttpStatusCode.OK, body: String = TOKEN_JSON, down: Boolean = false) =
        FakeDropbox { req, _ -> if (down) error("connect failed ${req.url}") else json(body, status) }

    private class Run(val fake: FakeDropbox, val callbacks: DropboxOAuthCallbackRegistry = DropboxOAuthCallbackRegistry(), key: String = TEST_KEY, waitMs: Long = DropboxSignIn.WAIT_MS) {
        var connectedWith: Pair<String?, String?>? = null
        var outcome: DropboxConnectOutcome = DropboxConnectOutcome.Connected("srv-1")
        var opened: String? = null
        val disconnected = mutableListOf<String>()
        val signIn = DropboxSignIn(
            config = DropboxConfiguration(key),
            http = { fake.client },
            callbacks = callbacks,
            connect = { grant, reconnect -> connectedWith = grant.accountId to reconnect; outcome },
            waitMs = waitMs,
            disconnect = { disconnected += it },
        )

        /** The browser comes back with [query] appended to Parrot's address, carrying the sign-in's own state. */
        suspend fun cameBack(query: (state: String) -> String, reconnect: String? = null, replace: Boolean = false) = signIn.signIn(reconnect, replace) { url ->
            opened = url
            val state = Url(url).parameters["state"]!!
            callbacks.handleRedirect("parrot://dropbox/callback?" + query(state))
        }
    }

    @Test
    fun `a token seal that fails ends as Failed`() = runTest {
        val run = Run(fake())
        val signIn = DropboxSignIn(
            config = DropboxConfiguration(TEST_KEY),
            http = { run.fake.client },
            callbacks = run.callbacks,
            connect = { _, _ -> error("Could not seal the token") },
        )
        val result = signIn.signIn(null) { url ->
            run.callbacks.handleRedirect("parrot://dropbox/callback?code=C1&state=" + Url(url).parameters["state"]!!)
        }
        assertIs<DropboxSignInResult.Failed>(result)
    }

    @Test
    fun `the wait for the browser is fifteen minutes`() {
        assertEquals(15 * 60 * 1000L, DropboxSignIn.WAIT_MS)
    }

    @Test
    fun `a granted sign-in connects the account and opens only Dropbox's own page`() = runTest {
        val run = Run(fake())
        val result = run.cameBack({ "code=C1&state=$it" })
        assertEquals("srv-1", assertIs<DropboxSignInResult.Connected>(result).serverId)
        assertEquals("dbid:acct" to null, run.connectedWith)
        val url = Url(run.opened!!)
        assertEquals("www.dropbox.com", url.host)
        assertEquals("S256", url.parameters["code_challenge_method"])
        assertFalse(run.opened!!.contains("secret"))
    }

    @Test
    fun `a reconnect hands the server it was started for to the connection`() = runTest {
        val run = Run(fake())
        run.outcome = DropboxConnectOutcome.Reconnected("srv-9")
        assertIs<DropboxSignInResult.Reconnected>(run.cameBack({ "code=C1&state=$it" }, reconnect = "srv-9"))
        assertEquals("dbid:acct" to "srv-9", run.connectedWith)
    }

    @Test
    fun `another account on a reconnect is its own result`() = runTest {
        val run = Run(fake())
        run.outcome = DropboxConnectOutcome.OtherAccount
        assertIs<DropboxSignInResult.OtherAccount>(run.cameBack({ "code=C1&state=$it" }, reconnect = "srv-9"))
    }

    @Test
    fun `using the other account replaces the old server`() = runTest {
        val run = Run(fake())
        run.outcome = DropboxConnectOutcome.Connected("srv-2")
        val result = run.cameBack({ "code=C1&state=$it" }, reconnect = "srv-9", replace = true)
        assertEquals("srv-2", assertIs<DropboxSignInResult.Connected>(result).serverId)
        assertEquals("dbid:acct" to null, run.connectedWith)
        assertEquals(listOf("srv-9"), run.disconnected)
    }

    @Test
    fun `a failed sign-in does not disconnect the old server`() = runTest {
        val run = Run(fake())
        assertIs<DropboxSignInResult.Refused>(run.cameBack({ "error=access_denied&state=$it" }, reconnect = "srv-9", replace = true))
        assertEquals(emptyList(), run.disconnected)
    }

    @Test
    fun `no account id in the grant is a failure`() = runTest {
        val run = Run(fake())
        run.outcome = DropboxConnectOutcome.NoAccount
        assertIs<DropboxSignInResult.Failed>(run.cameBack({ "code=C1&state=$it" }))
    }

    @Test
    fun `refusing access is Refused`() = runTest {
        val run = Run(fake())
        assertIs<DropboxSignInResult.Refused>(run.cameBack({ "error=access_denied&state=$it" }))
        assertEquals(null, run.connectedWith)
    }

    @Test
    fun `a provider error is Failed`() = runTest {
        assertIs<DropboxSignInResult.Failed>(Run(fake()).cameBack({ "error=server_error&state=$it" }))
    }

    @Test
    fun `no answer in time is TimedOut`() = runTest {
        val run = Run(fake(), waitMs = 1_000)
        assertIs<DropboxSignInResult.TimedOut>(run.signIn.signIn(null) { })
    }

    @Test
    fun `no connection while trading the code is Offline`() = runTest {
        val run = Run(fake(down = true))
        assertIs<DropboxSignInResult.Offline>(run.cameBack({ "code=C1&state=$it" }))
        assertEquals(null, run.connectedWith)
    }

    @Test
    fun `Dropbox rejecting the code is Failed`() = runTest {
        val run = Run(fake(HttpStatusCode.BadRequest, """{"error":"invalid_request"}"""))
        assertIs<DropboxSignInResult.Failed>(run.cameBack({ "code=C1&state=$it" }))
    }

    @Test
    fun `cancel while waiting is Cancelled`() = runTest {
        val run = Run(fake())
        val result = run.signIn.signIn(null) { run.signIn.cancel() }
        assertIs<DropboxSignInResult.Cancelled>(result)
    }

    @Test
    fun `a blank app key is Unavailable and contacts nobody`() = runTest {
        val run = Run(fake(), key = "")
        assertIs<DropboxSignInResult.Unavailable>(run.signIn.signIn(null) { error("no browser") })
        assertTrue(run.fake.requests.isEmpty())
    }
}

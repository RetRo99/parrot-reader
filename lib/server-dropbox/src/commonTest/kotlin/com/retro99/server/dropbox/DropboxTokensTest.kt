package com.retro99.server.dropbox

import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class DropboxTokensTest {
    private var now = 0L
    private val fake = FakeDropbox { _, n ->
        json("""{"access_token":"AT-$n","token_type":"bearer","expires_in":14400}""")
    }
    private val tokens = DropboxTokens(
        DropboxOAuth(DropboxConfiguration(TEST_KEY), fake.client),
        refreshToken = "RT-1",
        nowMs = { now },
    )

    @Test
    fun `first call refreshes and later calls reuse the token`() = runTest {
        assertEquals("AT-1", tokens.accessToken())
        assertEquals("AT-1", tokens.accessToken())
        assertEquals(1, fake.requests.size)
    }

    @Test
    fun `concurrent callers make one refresh call`() = runTest {
        val all = (1..5).map { async { tokens.accessToken() } }.awaitAll()
        assertEquals(List(5) { "AT-1" }, all)
        assertEquals(1, fake.requests.size)
    }

    @Test
    fun `a token within five minutes of expiry is refreshed`() = runTest {
        tokens.accessToken()
        now = (14400 - 299) * 1000L
        assertEquals("AT-2", tokens.accessToken())
    }

    @Test
    fun `a token with more than five minutes left is kept`() = runTest {
        tokens.accessToken()
        now = (14400 - 301) * 1000L
        assertEquals("AT-1", tokens.accessToken())
    }

    @Test
    fun `invalidate forces the next refresh`() = runTest {
        tokens.accessToken()
        tokens.invalidate()
        assertEquals("AT-2", tokens.accessToken())
    }

    @Test
    fun `revoked refresh token raises reconnect`() = runTest {
        val revoked = FakeDropbox { _, _ -> json("""{"error":"invalid_grant"}""", HttpStatusCode.BadRequest) }
        val t = DropboxTokens(DropboxOAuth(DropboxConfiguration(TEST_KEY), revoked.client), "RT-x") { 0L }
        assertFailsWith<DropboxException.ReconnectRequired> { t.accessToken() }
    }
}

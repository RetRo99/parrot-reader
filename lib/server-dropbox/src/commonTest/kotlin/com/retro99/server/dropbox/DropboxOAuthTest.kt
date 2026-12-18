package com.retro99.server.dropbox

import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.Url
import io.ktor.http.parseQueryString
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DropboxOAuthTest {
    private val fake = FakeDropbox { _, _ -> json(TOKEN_JSON) }
    private val oauth = DropboxOAuth(DropboxConfiguration(TEST_KEY), fake.client)

    @Test
    fun `verifier is 43 to 128 hex characters`() {
        val verifier = DropboxPkce.generate().verifier
        assertTrue(verifier.length in 43..128)
        assertTrue(verifier.all { it in "0123456789abcdef" })
    }

    @Test
    fun `challenge matches the RFC 7636 example`() {
        assertEquals(
            "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM",
            DropboxPkce.challengeFor("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"),
        )
    }

    @Test
    fun `two verifiers differ`() {
        assertTrue(DropboxPkce.generate().verifier != DropboxPkce.generate().verifier)
    }

    @Test
    fun `authorize URL carries every required parameter`() {
        val auth = oauth.beginAuthorization()
        val url = Url(auth.url)
        assertEquals("www.dropbox.com", url.host)
        assertEquals("/oauth2/authorize", url.encodedPath)
        val q = parseQueryString(url.encodedQuery)
        assertEquals(TEST_KEY, q["client_id"])
        assertEquals("code", q["response_type"])
        assertEquals("S256", q["code_challenge_method"])
        assertEquals(DropboxPkce.challengeFor(auth.verifier), q["code_challenge"])
        assertEquals("offline", q["token_access_type"])
        assertEquals("files.metadata.read files.content.read files.content.write", q["scope"])
        assertEquals("parrot://dropbox/callback", q["redirect_uri"])
        assertEquals(auth.state, q["state"])
        assertFalse(auth.url.contains(auth.verifier))
        assertTrue(q["state"]!!.length >= 32)
    }

    @Test
    fun `code exchange posts the verifier and no secret`() = runTest {
        val grant = oauth.exchangeCode("the-code", "the-verifier")
        val body = parseQueryString(fake.bodies.single())
        assertEquals(HttpMethod.Post, fake.requests.single().method)
        assertEquals("api.dropboxapi.com", fake.requests.single().url.host)
        assertEquals("/oauth2/token", fake.requests.single().route)
        assertEquals("authorization_code", body["grant_type"])
        assertEquals("the-code", body["code"])
        assertEquals("the-verifier", body["code_verifier"])
        assertEquals(TEST_KEY, body["client_id"])
        assertEquals("parrot://dropbox/callback", body["redirect_uri"])
        assertNull(body["client_secret"])
        assertNull(fake.requests.single().headers["Authorization"])
        assertEquals("RT-1", grant.refreshToken)
        assertEquals("AT-1", grant.accessToken)
        assertEquals("dbid:acct", grant.accountId)
        assertEquals(14400, grant.expiresInSeconds)
    }

    @Test
    fun `refresh posts the refresh token and no secret`() = runTest {
        val token = oauth.refresh("RT-1")
        val body = parseQueryString(fake.bodies.single())
        assertEquals("refresh_token", body["grant_type"])
        assertEquals("RT-1", body["refresh_token"])
        assertEquals(TEST_KEY, body["client_id"])
        assertNull(body["client_secret"])
        assertEquals("AT-1", token.accessToken)
    }

    @Test
    fun `revoked refresh token means reconnect`() = runTest {
        val revoked = FakeDropbox { _, _ -> json("""{"error":"invalid_grant"}""", HttpStatusCode.BadRequest) }
        assertFailsWith<DropboxException.ReconnectRequired> {
            DropboxOAuth(DropboxConfiguration(TEST_KEY), revoked.client).refresh("RT-gone")
        }
    }

    @Test
    fun `other token errors do not leak the response`() = runTest {
        val broken = FakeDropbox { _, _ -> json("""{"error":"x","error_description":"RT-1 secret"}""", HttpStatusCode.InternalServerError) }
        val error = assertFailsWith<DropboxException.Http> {
            DropboxOAuth(DropboxConfiguration(TEST_KEY), broken.client).exchangeCode("c", "v")
        }
        assertEquals(500, error.status)
        assertFalse(error.toString().contains("RT-1"))
    }

    @Test
    fun `no app key contacts nothing`() = runTest {
        val off = DropboxOAuth(DropboxConfiguration(""), fake.client)
        assertFailsWith<DropboxException.NotConfigured> { off.beginAuthorization() }
        assertFailsWith<DropboxException.NotConfigured> { off.exchangeCode("c", "v") }
        assertFailsWith<DropboxException.NotConfigured> { off.refresh("r") }
        assertTrue(fake.requests.isEmpty())
    }

    @Test
    fun `tokens never appear in toString`() = runTest {
        val grant = oauth.exchangeCode("c", "v")
        val text = grant.toString() + oauth.refresh("RT-1").toString()
        assertFalse(text.contains("AT-1"))
        assertFalse(text.contains("RT-1"))
    }
}

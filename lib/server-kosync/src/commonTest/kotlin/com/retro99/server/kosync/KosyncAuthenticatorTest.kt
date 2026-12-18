package com.retro99.server.kosync

import com.github.michaelbull.result.getError
import com.github.michaelbull.result.get
import com.retro99.base.result.AppError
import com.retro99.server.api.ServerProbeOutcome
import com.retro99.server.api.ServerType
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

private val KEY = kosyncKey("correct horse")

private fun MockRequestHandleScope.json(status: HttpStatusCode, body: String): HttpResponseData =
    respond(body, status, headersOf(HttpHeaders.ContentType, "application/json"))

private class AuthRig(handler: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData) {
    val requests = mutableListOf<HttpRequestData>()
    val authenticator = KosyncAuthenticator { baseUrl ->
        KosyncApi(HttpClient(MockEngine { request -> requests += request; handler(request) }), baseUrl)
    }
}

class KosyncAuthenticatorTest {

    @Test
    fun `it is the authenticator of the kosync server type`() {
        assertEquals(ServerType.Kosync, AuthRig { json(HttpStatusCode.OK, "{}") }.authenticator.serverType)
    }

    @Test
    fun `login sends the md5 key and returns it as the access token`() = runTest {
        val rig = AuthRig { json(HttpStatusCode.OK, """{"authorized":"OK"}""") }

        val credentials = assertNotNull(rig.authenticator.login("http://nas.home:17200", "rok", "correct horse").get())

        assertEquals("rok", credentials.username)
        assertEquals(KEY, credentials.accessToken)
        assertEquals(null, credentials.refreshToken)
        assertEquals(null, credentials.expiresAt)
        val request = rig.requests.single()
        assertEquals(KEY, request.headers["x-auth-key"])
        assertEquals("http://nas.home:17200/users/auth", request.url.toString())
        assertFalse(request.url.toString().contains("correct horse"))
        assertFalse(request.headers.entries().any { (_, values) -> values.any { it.contains("correct horse") } })
    }

    @Test
    fun `login with a wrong password is invalid credentials`() = runTest {
        val rig = AuthRig { json(HttpStatusCode.Unauthorized, """{"code":2001,"message":"Unauthorized"}""") }

        val error = assertIs<AppError.AuthError>(rig.authenticator.login("http://nas.home:17200", "rok", "nope").getError())

        assertTrue(error.isInvalidCredentials)
    }

    @Test
    fun `login to a server that is down is a connectivity error`() = runTest {
        val rig = AuthRig { respond("error code: 522", HttpStatusCode(522, "x")) }

        val error = assertIs<AppError.NetworkError>(rig.authenticator.login("https://sync.koreader.rocks", "rok", "pw").getError())

        assertTrue(error.isConnectivity)
        assertTrue(error.message.orEmpty().contains("522"), error.message)
    }

    @Test
    fun `login to something that is not a kosync server is a server error that says so`() = runTest {
        val rig = AuthRig { respond("<html>Welcome</html>", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "text/html")) }

        val error = assertIs<AppError.ApiError>(rig.authenticator.login("http://example.org", "rok", "pw").getError())

        assertTrue(error.message.orEmpty().contains("KOReader", ignoreCase = true), error.message)
    }

    @Test
    fun `no error text contains the key or the password`() = runTest {
        val statuses = listOf(401, 412, 500, 522)
        for (status in statuses) {
            val rig = AuthRig { respond("x", HttpStatusCode(status, "x")) }
            val text = rig.authenticator.login("http://nas.home:17200", "rok", "correct horse").getError().toString()
            assertFalse(text.contains(KEY), text)
            assertFalse(text.contains("correct horse"), text)
        }
    }

    @Test
    fun `signUp registers with the md5 key and returns the credentials`() = runTest {
        val rig = AuthRig { json(HttpStatusCode.Created, """{"username":"rok"}""") }

        val result = rig.authenticator.signUp("http://nas.home:17200", "rok", "correct horse")

        val credentials = assertIs<KosyncResult.Success<com.retro99.server.api.ServerCredentials>>(result).value
        assertEquals(KEY, credentials.accessToken)
        assertEquals("rok", credentials.username)
        assertEquals("POST http://nas.home:17200/users/create", rig.requests.single().let { "${it.method.value} ${it.url}" })
    }

    @Test
    fun `signUp keeps the typed reasons the screen needs`() = runTest {
        val taken = AuthRig { json(HttpStatusCode.PaymentRequired, """{"code":2002,"message":"Username is already registered."}""") }
        val closed = AuthRig { json(HttpStatusCode.PaymentRequired, """{"code":2005,"message":"User registration is disabled."}""") }

        assertEquals(KosyncError.UserExists, assertIs<KosyncResult.Failure>(taken.authenticator.signUp("http://x", "rok", "pw")).error)
        assertEquals(KosyncError.RegistrationClosed, assertIs<KosyncResult.Failure>(closed.authenticator.signUp("http://x", "rok", "pw")).error)
    }

    @Test
    fun `there is no token to refresh`() = runTest {
        val rig = AuthRig { json(HttpStatusCode.OK, "{}") }

        assertIs<AppError.AuthError>(rig.authenticator.refreshToken("http://nas.home:17200", "x").getError())
    }

    @Test
    fun `validateServer and probe use the healthcheck`() = runTest {
        val ok = AuthRig { json(HttpStatusCode.OK, """{"state":"OK"}""") }
        val html = AuthRig { respond("<html>x</html>", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "text/html")) }
        val down = AuthRig { respond("error code: 522", HttpStatusCode(522, "x")) }

        assertEquals(true, assertNotNull(ok.authenticator.validateServer("http://x").get()).isValid)
        assertEquals(ServerProbeOutcome.Match(), ok.authenticator.probe("http://x"))
        assertEquals("/healthcheck", ok.requests.first().url.encodedPath)

        assertEquals(false, assertNotNull(html.authenticator.validateServer("http://x").get()).isValid)
        assertEquals(ServerProbeOutcome.Mismatch, html.authenticator.probe("http://x"))

        assertEquals(false, assertNotNull(down.authenticator.validateServer("http://x").get()).isValid)
        assertEquals(ServerProbeOutcome.Unreachable, down.authenticator.probe("http://x"))
    }
}

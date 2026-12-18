package com.retro99.server.kosync

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import com.retro99.server.api.KosyncProblem
import kotlin.test.Test
import kotlinx.coroutines.withContext
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val ACCEPT = "application/vnd.koreader.v1+json"
private val AUTH = KosyncAuth("rok", "5f4dcc3b5aa765d61d8327deb882cf99")
private const val DOC = "9c8d6fe49b76f8639cba80fb884fa32a"
private const val HTML_404 = "<html>\n<head><title>404 Not Found</title></head>\n<body><center><h1>404 Not Found</h1></center></body>\n</html>"

private fun MockRequestHandleScope.json(status: HttpStatusCode, body: String): HttpResponseData =
    respond(body, status, headersOf(HttpHeaders.ContentType, "application/json"))

private fun MockRequestHandleScope.html(status: HttpStatusCode, body: String = HTML_404): HttpResponseData =
    respond(body, status, headersOf(HttpHeaders.ContentType, "text/html"))

private fun MockRequestHandleScope.error(status: HttpStatusCode, code: Int, message: String): HttpResponseData =
    json(status, """{"code":$code,"message":"$message"}""")

private class Rig(handler: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData) {
    val requests = mutableListOf<HttpRequestData>()
    val api = KosyncApi(
        client = HttpClient(MockEngine { request -> requests += request; handler(request) }),
        baseUrl = "http://nas.home:17200/",
    )
}

private fun failure(result: KosyncResult<*>): KosyncError = assertIs<KosyncResult.Failure>(result).error

class KosyncApiTest {

    // ---- headers and addresses -------------------------------------------------

    @Test
    fun `every call carries exactly the koreader Accept header`() = runTest {
        val rig = Rig { request ->
            when (request.url.encodedPath) {
                "/healthcheck" -> json(HttpStatusCode.OK, """{"state":"OK"}""")
                "/users/create" -> json(HttpStatusCode.Created, """{"username":"rok"}""")
                "/users/auth" -> json(HttpStatusCode.OK, """{"authorized":"OK"}""")
                "/syncs/progress" -> json(HttpStatusCode.OK, """{"document":"$DOC","timestamp":1794482771}""")
                else -> json(HttpStatusCode.OK, "{}")
            }
        }

        rig.api.healthcheck()
        rig.api.register("rok", AUTH.key)
        rig.api.authenticate(AUTH)
        rig.api.getProgress(AUTH, DOC)
        rig.api.putProgress(AUTH, KosyncPutProgress(DOC, "3", 0.6, "Parrot", "dev-1"))

        assertEquals(5, rig.requests.size)
        rig.requests.forEach { request ->
            assertEquals(listOf(ACCEPT), request.headers.getAll(HttpHeaders.Accept), request.url.toString())
        }
    }

    @Test
    fun `the right method and path for each call with the base slash trimmed`() = runTest {
        val rig = Rig { json(HttpStatusCode.OK, """{"authorized":"OK"}""") }

        rig.api.healthcheck()
        rig.api.register("rok", AUTH.key)
        rig.api.authenticate(AUTH)
        rig.api.getProgress(AUTH, DOC)
        rig.api.putProgress(AUTH, KosyncPutProgress(DOC, "3", 0.6, "Parrot", "dev-1"))

        assertEquals(
            listOf(
                "GET http://nas.home:17200/healthcheck",
                "POST http://nas.home:17200/users/create",
                "GET http://nas.home:17200/users/auth",
                "GET http://nas.home:17200/syncs/progress/$DOC",
                "PUT http://nas.home:17200/syncs/progress",
            ),
            rig.requests.map { "${it.method.value} ${it.url}" },
        )
    }

    @Test
    fun `a base url with a path keeps it`() = runTest {
        val requests = mutableListOf<HttpRequestData>()
        val api = KosyncApi(HttpClient(MockEngine { request -> requests += request; json(HttpStatusCode.OK, """{"authorized":"OK"}""") }), "https://host.example/kosync/")

        api.authenticate(AUTH)

        assertEquals("https://host.example/kosync/users/auth", requests.single().url.toString())
    }

    @Test
    fun `auth headers go on auth and progress calls and not on healthcheck or register`() = runTest {
        val rig = Rig { json(HttpStatusCode.OK, """{"authorized":"OK"}""") }

        rig.api.healthcheck()
        rig.api.register("rok", AUTH.key)
        rig.api.authenticate(AUTH)
        rig.api.getProgress(AUTH, DOC)
        rig.api.putProgress(AUTH, KosyncPutProgress(DOC, "3", 0.6, "Parrot", "dev-1"))

        val (health, register, auth, get, put) = rig.requests
        assertNull(health.headers["x-auth-user"])
        assertNull(health.headers["x-auth-key"])
        assertNull(register.headers["x-auth-user"])
        assertNull(register.headers["x-auth-key"])
        listOf(auth, get, put).forEach { request ->
            assertEquals("rok", request.headers["x-auth-user"])
            assertEquals(AUTH.key, request.headers["x-auth-key"])
        }
    }

    @Test
    fun `the key is never in a url`() = runTest {
        val rig = Rig { json(HttpStatusCode.OK, """{"authorized":"OK"}""") }

        rig.api.register("rok", AUTH.key)
        rig.api.authenticate(AUTH)
        rig.api.getProgress(AUTH, DOC)
        rig.api.putProgress(AUTH, KosyncPutProgress(DOC, "3", 0.6, "Parrot", "dev-1"))

        rig.requests.forEach { request -> assertFalse(request.url.toString().contains(AUTH.key), request.url.toString()) }
    }

    @Test
    fun `no failure text contains the key`() = runTest {
        val rig = Rig { error(HttpStatusCode.Unauthorized, 2001, "Unauthorized") }

        val results = listOf(rig.api.authenticate(AUTH), rig.api.getProgress(AUTH, DOC), rig.api.putProgress(AUTH, KosyncPutProgress(DOC, "3", 0.6, "Parrot", "dev-1")))

        results.forEach { result -> assertFalse(result.toString().contains(AUTH.key), result.toString()) }
    }

    // ---- healthcheck -----------------------------------------------------------

    @Test
    fun `healthcheck 200 is success`() = runTest {
        val rig = Rig { json(HttpStatusCode.OK, """{"state":"OK"}""") }

        assertIs<KosyncResult.Success<Unit>>(rig.api.healthcheck())
    }

    @Test
    fun `healthcheck on a server that answers an HTML page is a bad server`() = runTest {
        val rig = Rig { html(HttpStatusCode.OK, "<html><body>Welcome to nginx</body></html>") }

        assertEquals(KosyncError.BadServer(200, KosyncBadServer.NotKosync), failure(rig.api.healthcheck()))
    }

    // ---- register --------------------------------------------------------------

    @Test
    fun `register 201 returns the username and sends the key as the password`() = runTest {
        val rig = Rig { json(HttpStatusCode.Created, """{"username":"rok"}""") }

        val result = rig.api.register("rok", AUTH.key)

        assertEquals("rok", assertIs<KosyncResult.Success<String>>(result).value)
        val request = rig.requests.single()
        assertEquals("application/json", request.body.contentType?.withoutParameters()?.toString())
        val body = Json.parseToJsonElement(request.body.toByteArray().decodeToString()).jsonObject
        assertEquals(setOf("username", "password"), body.keys)
        assertEquals("rok", body.getValue("username").jsonPrimitive.content)
        assertEquals(AUTH.key, body.getValue("password").jsonPrimitive.content)
    }

    @Test
    fun `register 402 with 2002 is user exists`() = runTest {
        val rig = Rig { error(HttpStatusCode.PaymentRequired, 2002, "Username is already registered.") }

        assertEquals(KosyncError.UserExists, failure(rig.api.register("rok", AUTH.key)))
    }

    @Test
    fun `register 402 with 2005 is registration closed`() = runTest {
        val rig = Rig { error(HttpStatusCode.PaymentRequired, 2005, "User registration is disabled.") }

        assertEquals(KosyncError.RegistrationClosed, failure(rig.api.register("rok", AUTH.key)))
    }

    @Test
    fun `register 403 with 2003 is an invalid request`() = runTest {
        val rig = Rig { error(HttpStatusCode.Forbidden, 2003, "Invalid request") }

        assertEquals(KosyncError.InvalidRequest(2003, "Invalid request"), failure(rig.api.register("a:b", AUTH.key)))
    }

    @Test
    fun `register 500 HTML is a server error and not a crash`() = runTest {
        val rig = Rig { html(HttpStatusCode.InternalServerError, "<html><head><title>500 Internal Server Error</title></head></html>") }

        assertEquals(KosyncError.ServerError(500, null, null), failure(rig.api.register("rok", AUTH.key)))
    }

    @Test
    fun `register 402 without a readable code is a server error`() = runTest {
        val rig = Rig { html(HttpStatusCode.PaymentRequired, "Payment Required") }

        assertEquals(KosyncError.ServerError(402, null, null), failure(rig.api.register("rok", AUTH.key)))
    }

    // ---- auth ------------------------------------------------------------------

    @Test
    fun `auth 200 authorized OK is success`() = runTest {
        val rig = Rig { json(HttpStatusCode.OK, """{"authorized":"OK"}""") }

        assertIs<KosyncResult.Success<Unit>>(rig.api.authenticate(AUTH))
    }

    @Test
    fun `auth 401 with 2001 is unauthorized`() = runTest {
        val rig = Rig { error(HttpStatusCode.Unauthorized, 2001, "Unauthorized") }

        assertEquals(KosyncError.Unauthorized, failure(rig.api.authenticate(AUTH)))
    }

    @Test
    fun `auth 401 with an HTML body is still unauthorized`() = runTest {
        val rig = Rig { html(HttpStatusCode.Unauthorized, "<html>401 Authorization Required</html>") }

        assertEquals(KosyncError.Unauthorized, failure(rig.api.authenticate(AUTH)))
    }

    @Test
    fun `auth 412 means the Accept rule was not met and the server is not one Parrot can use`() = runTest {
        val rig = Rig { error(HttpStatusCode.PreconditionFailed, 101, "Invalid Accept header format.") }

        assertEquals(KosyncError.BadServer(412, KosyncBadServer.AcceptRejected), failure(rig.api.authenticate(AUTH)))
    }

    @Test
    fun `auth 404 HTML is a bad server`() = runTest {
        val rig = Rig { html(HttpStatusCode.NotFound) }

        assertEquals(KosyncError.BadServer(404, KosyncBadServer.NotKosync), failure(rig.api.authenticate(AUTH)))
    }

    @Test
    fun `auth 200 with an HTML page is a bad server`() = runTest {
        val rig = Rig { html(HttpStatusCode.OK, "<html><body>Sign in</body></html>") }

        assertEquals(KosyncError.BadServer(200, KosyncBadServer.NotKosync), failure(rig.api.authenticate(AUTH)))
    }

    // ---- server down and transport ----------------------------------------------

    @Test
    fun `cloudflare 522 is the server unreachable with its status`() = runTest {
        val rig = Rig { respond("error code: 522", HttpStatusCode(522, "Connection timed out"), headersOf(HttpHeaders.ContentType, "text/plain")) }

        assertEquals(KosyncError.Unreachable(522), failure(rig.api.healthcheck()))
        assertEquals(KosyncError.Unreachable(522), failure(rig.api.authenticate(AUTH)))
        assertEquals(KosyncError.Unreachable(522), failure(rig.api.getProgress(AUTH, DOC)))
        assertEquals(KosyncError.Unreachable(522), failure(rig.api.putProgress(AUTH, KosyncPutProgress(DOC, "3", 0.6, "Parrot", "d"))))
    }

    @Test
    fun `gateway statuses 502 503 504 and the 52x family are unreachable and other 5xx is a server error`() = runTest {
        for (status in listOf(502, 503, 504, 520, 521, 522, 523, 524)) {
            val rig = Rig { html(HttpStatusCode(status, "x"), "gateway") }
            assertEquals(KosyncError.Unreachable(status), failure(rig.api.authenticate(AUTH)), "status $status")
        }
        val rig = Rig { error(HttpStatusCode.InternalServerError, 1000, "Unknown server error") }
        assertEquals(KosyncError.ServerError(500, 1000, "Unknown server error"), failure(rig.api.authenticate(AUTH)))
    }

    @Test
    fun `a transport failure is unreachable with no status`() = runTest {
        val api = KosyncApi(HttpClient(MockEngine { throw RuntimeException("Unable to resolve host nas.home") }), "http://nas.home:17200")

        assertEquals(KosyncError.Unreachable(null), failure(api.authenticate(AUTH)))
    }

    @Test
    fun `a certificate failure is unreachable and says it is the certificate`() = runTest {
        val api = KosyncApi(HttpClient(MockEngine { throw RuntimeException("Error Domain=NSURLErrorDomain Code=-1202 \"The certificate for this server is invalid.\"") }), "https://nas.home:7200")

        assertEquals(KosyncError.Unreachable(null, isCertificate = true), failure(api.authenticate(AUTH)))
        assertEquals(KosyncProblem.CertificateNotTrusted, failure(api.authenticate(AUTH)).toProblem())
    }

    @Test
    fun `a certificate failure on a guessed https try stays plain unreachable`() = runTest {
        val api = KosyncApi(HttpClient(MockEngine { throw RuntimeException("SSL handshake failed") }), "https://nas.home:7200")

        assertEquals(KosyncError.Unreachable(null), failure(withContext(KosyncGuessedScheme) { api.authenticate(AUTH) }))
    }

    @Test
    fun `a timeout is unreachable and says so`() = runTest {
        val api = KosyncApi(HttpClient(MockEngine { throw HttpRequestTimeoutException("http://nas.home:17200/users/auth", 30_000) }), "http://nas.home:17200")

        assertEquals(KosyncError.Unreachable(null, isTimeout = true), failure(api.authenticate(AUTH)))
    }

    // ---- get progress ----------------------------------------------------------

    @Test
    fun `get progress with nothing stored is 200 empty object and means no progress`() = runTest {
        val rig = Rig { json(HttpStatusCode.OK, "{}") }

        assertNull(assertIs<KosyncResult.Success<KosyncRemoteProgress?>>(rig.api.getProgress(AUTH, DOC)).value)
    }

    @Test
    fun `get progress reads a stored epub position including escaped slashes`() = runTest {
        val body = """{"device":"Parrot","document":"$DOC","progress":"\/body\/DocFragment[3]\/body\/div\/p[2]\/text().10","timestamp":1794482771,"percentage":0.25,"device_id":"parrot-1"}"""
        val rig = Rig { json(HttpStatusCode.OK, body) }

        val progress = assertIs<KosyncResult.Success<KosyncRemoteProgress?>>(rig.api.getProgress(AUTH, DOC)).value

        assertEquals(
            KosyncRemoteProgress(DOC, "/body/DocFragment[3]/body/div/p[2]/text().10", 0.25, "Parrot", "parrot-1", 1794482771),
            progress,
        )
    }

    @Test
    fun `get progress reads a pdf page that came back as a string`() = runTest {
        val rig = Rig { json(HttpStatusCode.OK, """{"device":"Linux","document":"$DOC","progress":"3","timestamp":1794485105,"percentage":0.6,"device_id":"E820"}""") }

        val progress = assertIs<KosyncResult.Success<KosyncRemoteProgress?>>(rig.api.getProgress(AUTH, DOC)).value

        assertEquals("3", progress?.progress)
        assertEquals(0.6, progress?.percentage)
    }

    @Test
    fun `get progress tolerates a numeric progress and a string percentage`() = runTest {
        val rig = Rig { json(HttpStatusCode.OK, """{"document":"$DOC","progress":12,"percentage":"0.5","timestamp":"1794482771"}""") }

        val progress = assertIs<KosyncResult.Success<KosyncRemoteProgress?>>(rig.api.getProgress(AUTH, DOC)).value

        assertEquals(KosyncRemoteProgress(DOC, "12", 0.5, null, null, 1794482771), progress)
    }

    @Test
    fun `get progress with an empty progress string or no percentage is no progress`() = runTest {
        val empty = Rig { json(HttpStatusCode.OK, """{"document":"$DOC","progress":"","percentage":0,"device":"x","timestamp":1}""") }
        val noPercentage = Rig { json(HttpStatusCode.OK, """{"document":"$DOC","progress":"3","device":"x","timestamp":1}""") }

        assertNull(assertIs<KosyncResult.Success<KosyncRemoteProgress?>>(empty.api.getProgress(AUTH, DOC)).value)
        assertNull(assertIs<KosyncResult.Success<KosyncRemoteProgress?>>(noPercentage.api.getProgress(AUTH, DOC)).value)
    }

    @Test
    fun `get progress 404 is a bad server and never no progress`() = runTest {
        // The real server answers 200 {} for a missing place. A 404 is a proxy or a wrong path: it must not read as
        // "nothing stored", or a client could push over a place that is really there.
        val html = Rig { html(HttpStatusCode.NotFound) }
        val json = Rig { error(HttpStatusCode.NotFound, 404, "No progress") }

        assertEquals(KosyncError.BadServer(404, KosyncBadServer.NotKosync), failure(html.api.getProgress(AUTH, DOC)))
        assertEquals(KosyncError.BadServer(404, KosyncBadServer.NotKosync), failure(json.api.getProgress(AUTH, DOC)))
    }

    @Test
    fun `get progress 401 is unauthorized`() = runTest {
        val rig = Rig { error(HttpStatusCode.Unauthorized, 2001, "Unauthorized") }

        assertEquals(KosyncError.Unauthorized, failure(rig.api.getProgress(AUTH, DOC)))
    }

    @Test
    fun `get progress 200 with an HTML page is a bad server`() = runTest {
        val rig = Rig { html(HttpStatusCode.OK, "<html>login</html>") }

        assertEquals(KosyncError.BadServer(200, KosyncBadServer.NotKosync), failure(rig.api.getProgress(AUTH, DOC)))
    }

    @Test
    fun `get progress 412 is a bad server`() = runTest {
        val rig = Rig { error(HttpStatusCode.PreconditionFailed, 101, "Invalid Accept header format.") }

        assertEquals(KosyncError.BadServer(412, KosyncBadServer.AcceptRejected), failure(rig.api.getProgress(AUTH, DOC)))
    }

    // ---- put progress ----------------------------------------------------------

    @Test
    fun `put progress sends progress as a string and the percentage as a number`() = runTest {
        val rig = Rig { json(HttpStatusCode.OK, """{"document":"$DOC","timestamp":1794482771}""") }

        val result = rig.api.putProgress(AUTH, KosyncPutProgress(DOC, "3", 0.6, "Parrot", "parrot-1"))

        assertEquals(KosyncAck(DOC, 1794482771), assertIs<KosyncResult.Success<KosyncAck>>(result).value)
        val request = rig.requests.single()
        assertEquals("application/json", request.body.contentType?.withoutParameters()?.toString())
        val body = Json.parseToJsonElement(request.body.toByteArray().decodeToString()).jsonObject
        assertEquals(setOf("document", "progress", "percentage", "device", "device_id"), body.keys)
        assertEquals(JsonPrimitive("3"), body.getValue("progress"))
        assertTrue((body.getValue("progress") as JsonPrimitive).isString)
        assertFalse((body.getValue("percentage") as JsonPrimitive).isString)
        assertEquals(0.6, body.getValue("percentage").jsonPrimitive.content.toDouble())
        assertEquals("Parrot", body.getValue("device").jsonPrimitive.content)
        assertEquals("parrot-1", body.getValue("device_id").jsonPrimitive.content)
        assertEquals(DOC, body.getValue("document").jsonPrimitive.content)
        assertTrue(body is JsonObject)
    }

    @Test
    fun `put progress sends an epub xpointer verbatim`() = runTest {
        val rig = Rig { json(HttpStatusCode.OK, """{"document":"$DOC","timestamp":1}""") }
        val pointer = "/body/DocFragment[2]/body/div/p[1]/text()[1].12"

        rig.api.putProgress(AUTH, KosyncPutProgress(DOC, pointer, 0.3333, "Parrot", "parrot-1"))

        val body = Json.parseToJsonElement(rig.requests.single().body.toByteArray().decodeToString()).jsonObject
        assertEquals(pointer, body.getValue("progress").jsonPrimitive.content)
    }

    @Test
    fun `put progress 403 with 2003 and 2004 are invalid requests`() = runTest {
        val missingDevice = Rig { error(HttpStatusCode.Forbidden, 2003, "Invalid request") }
        val missingDocument = Rig { error(HttpStatusCode.Forbidden, 2004, "Field 'document' not provided.") }
        val put = KosyncPutProgress(DOC, "3", 0.6, "", "d")

        assertEquals(KosyncError.InvalidRequest(2003, "Invalid request"), failure(missingDevice.api.putProgress(AUTH, put)))
        assertEquals(KosyncError.InvalidRequest(2004, "Field 'document' not provided."), failure(missingDocument.api.putProgress(AUTH, put)))
    }

    @Test
    fun `put progress 401 is unauthorized`() = runTest {
        val rig = Rig { error(HttpStatusCode.Unauthorized, 2001, "Unauthorized") }

        assertEquals(KosyncError.Unauthorized, failure(rig.api.putProgress(AUTH, KosyncPutProgress(DOC, "3", 0.6, "Parrot", "d"))))
    }

    @Test
    fun `put progress 200 with an unreadable body is still accepted`() = runTest {
        val rig = Rig { json(HttpStatusCode.OK, "{}") }

        assertEquals(KosyncAck(null, null), assertIs<KosyncResult.Success<KosyncAck>>(rig.api.putProgress(AUTH, KosyncPutProgress(DOC, "3", 0.6, "Parrot", "d"))).value)
    }

    @Test
    fun `put progress 200 with an HTML page is a bad server and not an accepted write`() = runTest {
        val rig = Rig { html(HttpStatusCode.OK, "<html>ok</html>") }

        assertEquals(KosyncError.BadServer(200, KosyncBadServer.NotKosync), failure(rig.api.putProgress(AUTH, KosyncPutProgress(DOC, "3", 0.6, "Parrot", "d"))))
    }

    @Test
    fun `auth 200 without authorized OK is a bad server`() = runTest {
        for (body in listOf("{}", """{"authorized":"NO"}""", """{"authorized":""}""", """{"state":"OK"}""", """{"authorized":true}""")) {
            val rig = Rig { json(HttpStatusCode.OK, body) }
            assertEquals(KosyncError.BadServer(200, KosyncBadServer.NotKosync), failure(rig.api.authenticate(AUTH)), body)
        }
    }

    // ---- redirects: never followed, so the login never goes to another host -----------------------------

    private fun redirectingApi(status: HttpStatusCode, location: String?, requests: MutableList<HttpRequestData>) = KosyncApi(
        HttpClient(MockEngine { request ->
            requests += request
            if (location == null) respond("", status) else respond("", status, headersOf(HttpHeaders.Location, location))
        }),
        "http://nas.home:17200",
    )

    private val redirectStatuses = listOf(
        HttpStatusCode.MovedPermanently, HttpStatusCode.Found, HttpStatusCode.SeeOther,
        HttpStatusCode.TemporaryRedirect, HttpStatusCode.PermanentRedirect,
    )

    @Test
    fun `a GET redirect is not followed and is a bad server that names where it moved`() = runTest {
        for (status in redirectStatuses) {
            val requests = mutableListOf<HttpRequestData>()
            val api = redirectingApi(status, "https://sync.example.org/syncs/progress/$DOC", requests)

            val error = failure(api.getProgress(AUTH, DOC))

            assertEquals(KosyncError.BadServer(status.value, KosyncBadServer.Redirected, "https://sync.example.org/syncs/progress/$DOC"), error, status.toString())
            assertEquals(listOf("nas.home"), requests.map { it.url.host }, "only the typed host was asked: $status")
        }
    }

    @Test
    fun `a PUT redirect is not followed and is a bad server that names where it moved`() = runTest {
        for (status in redirectStatuses) {
            val requests = mutableListOf<HttpRequestData>()
            val api = redirectingApi(status, "https://sync.example.org/syncs/progress", requests)

            val error = failure(api.putProgress(AUTH, KosyncPutProgress(DOC, "3", 0.6, "Parrot", "d")))

            assertEquals(KosyncError.BadServer(status.value, KosyncBadServer.Redirected, "https://sync.example.org/syncs/progress"), error, status.toString())
            assertEquals(1, requests.size, status.toString())
        }
    }

    @Test
    fun `every call treats a redirect the same and sends the login only to the typed host`() = runTest {
        val requests = mutableListOf<HttpRequestData>()
        val api = redirectingApi(HttpStatusCode.Found, "https://elsewhere.example/", requests)

        val results = listOf(
            api.healthcheck(), api.register("rok", AUTH.key), api.authenticate(AUTH),
            api.getProgress(AUTH, DOC), api.putProgress(AUTH, KosyncPutProgress(DOC, "3", 0.6, "Parrot", "d")),
        )

        results.forEach { assertEquals(KosyncError.BadServer(302, KosyncBadServer.Redirected, "https://elsewhere.example/"), failure(it)) }
        assertEquals(5, requests.size)
        assertTrue(requests.all { it.url.host == "nas.home" })
    }

    @Test
    fun `a redirect without a location is still a bad server`() = runTest {
        val api = redirectingApi(HttpStatusCode.Found, null, mutableListOf())

        assertEquals(KosyncError.BadServer(302, KosyncBadServer.Redirected, null), failure(api.authenticate(AUTH)))
    }
}

package com.retro99.server.dropbox

import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.http.parseQueryString
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val FILE_A =
    """{".tag":"file","id":"id:A1","name":"Alpha Secret.epub","path_lower":"/books/alpha secret.epub","rev":"r1","size":100,"content_hash":"h1"}"""
private const val FILE_B =
    """{".tag":"file","id":"id:B2","name":"Beta.pdf","path_lower":"/books/beta.pdf","rev":"r2","size":200,"content_hash":"h2"}"""
private const val GONE = """{".tag":"deleted","name":"Old.epub","path_lower":"/books/old.epub"}"""
private const val FOLDER = """{".tag":"folder","id":"id:F","name":"Sub","path_lower":"/books/sub"}"""
private const val MYSTERY = """{".tag":"hologram","id":"id:Z","name":"Z"}"""

class DropboxApiTest {
    private val delays = mutableListOf<Long>()

    private fun api(fake: FakeDropbox, nowMs: () -> Long = { 0L }): DropboxApi {
        val config = DropboxConfiguration(TEST_KEY)
        val oauth = DropboxOAuth(config, fake.client)
        return DropboxApi(config, DropboxTokens(oauth, "RT-1", nowMs), fake.client) { delays += it }
    }

    /** Answers the token endpoint itself, everything else through [other]. */
    private fun server(other: io.ktor.client.engine.mock.MockRequestHandleScope.(io.ktor.client.request.HttpRequestData, Int) -> io.ktor.client.request.HttpResponseData) =
        FakeDropbox { req, n ->
            if (req.route == "/oauth2/token") {
                json("""{"access_token":"AT-$n","token_type":"bearer","expires_in":14400}""")
            } else {
                other(req, n)
            }
        }

    private val FakeDropbox.apiRequests get() = requests.filter { it.route != "/oauth2/token" }

    @Test
    fun `list_folder pages until has_more is false`() = runTest {
        val fake = server { req, _ ->
            when (req.route) {
                "/2/files/list_folder" -> json("""{"entries":[$FILE_A,$FOLDER],"cursor":"c1","has_more":true}""")
                "/2/files/list_folder/continue" -> json("""{"entries":[$GONE,$FILE_B],"cursor":"c2","has_more":false}""")
                else -> error("unexpected route")
            }
        }
        val api = api(fake)
        val first = api.listFolder("id:ROOT")
        assertTrue(first.hasMore)
        assertEquals("c1", first.cursor)
        val second = api.listFolderContinue(first.cursor)
        assertFalse(second.hasMore)

        val firstBody = Json.parseToJsonElement(fake.bodies[1]).jsonObject
        assertEquals("id:ROOT", firstBody["path"]!!.jsonPrimitive.content)
        assertTrue(firstBody["recursive"]!!.jsonPrimitive.boolean)
        assertFalse(firstBody["include_non_downloadable_files"]!!.jsonPrimitive.boolean)
        assertEquals("c1", Json.parseToJsonElement(fake.bodies[2]).jsonObject["cursor"]!!.jsonPrimitive.content)
        assertEquals("Bearer AT-1", fake.apiRequests.first().headers[HttpHeaders.Authorization])
        assertTrue(fake.apiRequests.all { it.url.host == "api.dropboxapi.com" && it.method == HttpMethod.Post })

        val a = first.entries[0]
        assertEquals(DropboxEntry.Kind.File, a.kind)
        assertEquals("id:A1", a.id)
        assertEquals("r1", a.rev)
        assertEquals(100L, a.size)
        assertEquals("h1", a.contentHash)
        assertEquals("/books/alpha secret.epub", a.pathLower)
        assertEquals(DropboxEntry.Kind.Folder, first.entries[1].kind)
        assertEquals(DropboxEntry.Kind.Deleted, second.entries[0].kind)
        assertNull(second.entries[0].id)
    }

    @Test
    fun `unknown entry types are ignored`() = runTest {
        val fake = server { _, _ -> json("""{"entries":[$MYSTERY,$FILE_A],"cursor":"c","has_more":false}""") }
        assertEquals(listOf("id:A1"), api(fake).listFolder("").entries.map { it.id })
    }

    @Test
    fun `entry toString hides the name`() = runTest {
        val fake = server { _, _ -> json("""{"entries":[$FILE_A],"cursor":"c","has_more":false}""") }
        val text = api(fake).listFolder("").entries.toString()
        assertFalse(text.contains("Alpha"))
        assertFalse(text.contains("A1"))
    }

    @Test
    fun `a continue 409 reset is a cursor reset`() = runTest {
        val fake = server { _, _ -> json("""{"error_summary":"reset/..","error":{".tag":"reset"}}""", HttpStatusCode.Conflict) }
        assertFailsWith<DropboxException.CursorReset> { api(fake).listFolderContinue("old") }
    }

    @Test
    fun `a list 409 path not found is a missing folder`() = runTest {
        val fake = server { _, _ ->
            json("""{"error_summary":"path/not_found/My Private Folder","error":{".tag":"path","path":{".tag":"not_found"}}}""", HttpStatusCode.Conflict)
        }
        val error = assertFailsWith<DropboxException.PathNotFound> { api(fake).listFolder("/My Private Folder") }
        assertFalse(error.toString().contains("Private"))
    }

    @Test
    fun `401 refreshes once and retries once`() = runTest {
        var calls = 0
        val fake = server { _, _ ->
            if (++calls == 1) json("""{"error":{".tag":"expired_access_token"}}""", HttpStatusCode.Unauthorized)
            else json("""{"entries":[],"cursor":"c","has_more":false}""")
        }
        api(fake).listFolder("")
        assertEquals(listOf("AT-1", "AT-3"), fake.apiRequests.map { it.headers[HttpHeaders.Authorization]!!.removePrefix("Bearer ") })
        assertEquals(2, fake.apiRequests.size)
    }

    @Test
    fun `a second 401 means reconnect`() = runTest {
        val fake = server { _, _ -> json("""{"error":{".tag":"invalid_access_token"}}""", HttpStatusCode.Unauthorized) }
        assertFailsWith<DropboxException.ReconnectRequired> { api(fake).listFolder("") }
        assertEquals(2, fake.apiRequests.size)
    }

    @Test
    fun `a revoked refresh token during 401 retry means reconnect`() = runTest {
        var tokenCalls = 0
        val fake = FakeDropbox { req, n ->
            when {
                req.route != "/oauth2/token" -> json("{}", HttpStatusCode.Unauthorized)
                ++tokenCalls == 1 -> json("""{"access_token":"AT-$n","token_type":"bearer","expires_in":14400}""")
                else -> json("""{"error":"invalid_grant"}""", HttpStatusCode.BadRequest)
            }
        }
        assertFailsWith<DropboxException.ReconnectRequired> { api(fake).listFolder("") }
    }

    @Test
    fun `429 waits Retry-After then continues the same call`() = runTest {
        var calls = 0
        val fake = server { _, _ ->
            if (++calls == 1) respond("{}", HttpStatusCode.TooManyRequests, headersOf(HttpHeaders.RetryAfter, "7"))
            else json("""{"entries":[],"cursor":"c","has_more":false}""")
        }
        api(fake).listFolderContinue("c0")
        assertEquals(listOf(7_000L), delays)
        assertEquals(2, fake.apiRequests.size)
        assertEquals(fake.bodies[fake.requests.indexOf(fake.apiRequests[0])], fake.bodies[fake.requests.indexOf(fake.apiRequests[1])])
    }

    @Test
    fun `a long Retry-After is capped at 60 seconds`() = runTest {
        var calls = 0
        val fake = server { _, _ ->
            if (++calls == 1) respond("{}", HttpStatusCode.TooManyRequests, headersOf(HttpHeaders.RetryAfter, "3600"))
            else json("""{"entries":[],"cursor":"c","has_more":false}""")
        }
        api(fake).listFolder("")
        assertEquals(listOf(60_000L), delays)
    }

    @Test
    fun `429 without Retry-After waits one second`() = runTest {
        var calls = 0
        val fake = server { _, _ ->
            if (++calls == 1) respond("{}", HttpStatusCode.TooManyRequests) else json("""{"entries":[],"cursor":"c","has_more":false}""")
        }
        api(fake).listFolder("")
        assertEquals(listOf(1_000L), delays)
    }

    @Test
    fun `five rate limited tries stop with a rate limit error`() = runTest {
        val fake = server { _, _ -> respond("{}", HttpStatusCode.TooManyRequests, headersOf(HttpHeaders.RetryAfter, "2")) }
        val error = assertFailsWith<DropboxException.RateLimited> { api(fake).listFolder("") }
        assertEquals(5, fake.apiRequests.size)
        assertEquals(2_000L, error.retryAfterMs)
    }

    @Test
    fun `403 and 500 become typed errors without the body`() = runTest {
        val forbidden = server { _, _ -> json("""{"error_summary":"Secret Team Name"}""", HttpStatusCode.Forbidden) }
        val f = assertFailsWith<DropboxException.Forbidden> { api(forbidden).listFolder("") }
        assertFalse(f.toString().contains("Secret"))
        val broken = server { _, _ -> json("""{"error_summary":"Secret Team Name"}""", HttpStatusCode.InternalServerError) }
        val h = assertFailsWith<DropboxException.Http> { api(broken).listFolder("") }
        assertEquals(500, h.status)
        assertFalse(h.toString().contains("Secret"))
    }

    @Test
    fun `download uses GET on the content host with the arg parameter`() = runTest {
        val fake = server { _, _ ->
            respond(ByteArray(2500), HttpStatusCode.OK, headersOf(HttpHeaders.ContentLength, "2500"))
        }
        val result = api(fake).download("id:A1")
        val request = fake.apiRequests.single()
        assertEquals(HttpMethod.Get, request.method)
        assertEquals("content.dropboxapi.com", request.url.host)
        assertEquals("/2/files/download", request.url.encodedPath)
        assertEquals("Bearer AT-1", request.headers[HttpHeaders.Authorization])
        assertEquals("""{"path":"id:A1"}""", request.url.parameters["arg"])
        assertEquals("arg=%7B%22path%22%3A%22id%3AA1%22%7D", request.url.encodedQuery)
        assertEquals(200, result.status)
        assertEquals(2500L, result.contentLength)
        assertEquals(2500L, result.bytesRead)
        assertNull(request.headers[HttpHeaders.Range])
    }

    @Test
    fun `downloadInto writes the whole body and counts it`() = runTest {
        val body = ByteArray(150_000) { (it % 251).toByte() }
        val fake = server { _, _ -> respond(body, HttpStatusCode.OK, headersOf(HttpHeaders.ContentLength, "${body.size}")) }
        val sink = okio.Buffer()

        val written = api(fake).downloadInto("/Parrot/Prepared audio/x", sink)

        assertEquals(150_000L, written)
        assertTrue(body.contentEquals(sink.readByteArray()))
        assertEquals("""{"path":"/Parrot/Prepared audio/x"}""", fake.apiRequests.single().url.parameters["arg"])
    }

    @Test
    fun `downloadInto stops at the limit and writes no more than it`() = runTest {
        val body = ByteArray(300_000) { 7 }
        val fake = server { _, _ -> respond(body, HttpStatusCode.OK, headersOf(HttpHeaders.ContentLength, "${body.size}")) }
        val sink = okio.Buffer()

        assertFailsWith<DropboxException.TooLarge> { api(fake).downloadInto("/Parrot/Prepared audio/x", sink, maxBytes = 100_000) }

        assertTrue(sink.size <= 100_000, "wrote ${sink.size}")
    }

    @Test
    fun `downloadInto of a body exactly at the limit is fine`() = runTest {
        val body = ByteArray(1000) { 7 }
        val fake = server { _, _ -> respond(body, HttpStatusCode.OK, headersOf(HttpHeaders.ContentLength, "1000")) }
        assertEquals(1000L, api(fake).downloadInto("/Parrot/Prepared audio/x", okio.Buffer(), maxBytes = 1000))
    }

    @Test
    fun `downloadInto of a missing file is path not found`() = runTest {
        val fake = server { _, _ ->
            respond("""{"error_summary":"path/not_found/..","error":{".tag":"path","path":{".tag":"not_found"}}}""", HttpStatusCode.Conflict)
        }
        assertFailsWith<DropboxException.PathNotFound> { api(fake).downloadInto("/Parrot/Prepared audio/x", okio.Buffer()) }
    }

    @Test
    fun `download URL for a stored path is pinned`() {
        assertEquals(
            "https://content.dropboxapi.com/2/files/download?arg=%7B%22path%22%3A%22id%3AA1%22%7D",
            DropboxApi.downloadUrl("id:A1"),
        )
    }

    @Test
    fun `a non-ASCII path is UTF-8 percent-encoded in the arg parameter`() {
        val url = DropboxApi.downloadUrl("/Folder/čšž Ω.epub")
        assertEquals(
            "https://content.dropboxapi.com/2/files/download?arg=%7B%22path%22%3A%22%2FFolder%2F%C4%8D%C5%A1%C5%BE+%CE%A9.epub%22%7D",
            url,
        )
    }

    @Test
    fun `download can ask for a byte range`() = runTest {
        val fake = server { _, _ ->
            respond(ByteArray(10), HttpStatusCode.PartialContent, headersOf(HttpHeaders.ContentRange, "bytes 0-9/2500"))
        }
        val result = api(fake).download("id:A1", firstByte = 0, lastByte = 9)
        assertEquals("bytes=0-9", fake.apiRequests.single().headers[HttpHeaders.Range])
        assertEquals(206, result.status)
        assertEquals("bytes 0-9/2500", result.contentRange)
        assertEquals(10L, result.bytesRead)
    }

    @Test
    fun `a ranged download answered 200 is refused because the server ignored the range`() = runTest {
        val fake = server { _, _ -> respond(ByteArray(2500), HttpStatusCode.OK, headersOf(HttpHeaders.ContentLength, "2500")) }
        val error = assertFailsWith<DropboxException.Http> { api(fake).download("id:A1", firstByte = 0, lastByte = 9) }
        assertEquals(200, error.status)
    }

    @Test
    fun `a range from the start with no end may be answered 200 with the whole file`() = runTest {
        val fake = server { _, _ -> respond(ByteArray(2500), HttpStatusCode.OK, headersOf(HttpHeaders.ContentLength, "2500")) }
        val result = api(fake).download("id:A1", firstByte = 0)
        assertEquals(200, result.status)
        assertEquals(2500L, result.bytesRead)
    }

    @Test
    fun `a range from the middle answered 200 is still refused`() = runTest {
        val fake = server { _, _ -> respond(ByteArray(2500), HttpStatusCode.OK, headersOf(HttpHeaders.ContentLength, "2500")) }
        assertFailsWith<DropboxException.Http> { api(fake).download("id:A1", firstByte = 5) }
    }

    @Test
    fun `a failed download holds no id no name and no token`() = runTest {
        val fake = server { _, _ ->
            json("""{"error_summary":"path/not_found/Alpha Secret.epub","error":{".tag":"path"}}""", HttpStatusCode.Conflict)
        }
        val error = assertFailsWith<DropboxException> { api(fake).download("id:A1") }
        val text = error.toString() + error.message + error.cause
        listOf("A1", "Alpha", "Secret", "AT-1", "RT-1", "arg=").forEach { assertFalse(text.contains(it), it) }
    }

    @Test
    fun `an engine error that names the URL is not passed on`() = runTest {
        val fake = server { req, _ -> throw RuntimeException("Connect timeout [url=${req.url}]") }
        val error = assertFailsWith<DropboxException.Network> { api(fake).download("id:A1") }
        assertNull(error.cause)
        assertFalse((error.toString() + error.message).contains("A1"))
    }

    @Test
    fun `no app key makes no request`() = runTest {
        val fake = server { _, _ -> json("{}") }
        val off = DropboxApi(DropboxConfiguration(""), DropboxTokens(DropboxOAuth(DropboxConfiguration(""), fake.client), "r") { 0L }, fake.client) {}
        assertFailsWith<DropboxException.NotConfigured> { off.listFolder("") }
        assertFailsWith<DropboxException.NotConfigured> { off.download("id:A1") }
        assertTrue(fake.requests.isEmpty())
    }

    @Test
    fun `read only guard allows only the read routes`() = runTest {
        val allowed = setOf("/oauth2/token", "/2/files/list_folder", "/2/files/list_folder/continue", "/2/files/download")
        val fake = FakeDropbox { req, n ->
            check(req.route in allowed) { "write or unknown route called: ${req.route}" }
            when (req.route) {
                "/oauth2/token" -> json("""{"access_token":"AT-$n","token_type":"bearer","expires_in":14400}""")
                "/2/files/download" -> respond(ByteArray(1))
                else -> json("""{"entries":[],"cursor":"c","has_more":false}""")
            }
        }
        val api = api(fake)
        api.listFolder("")
        api.listFolderContinue("c")
        api.download("id:A1")
        assertTrue(fake.requests.all { it.route in allowed })
    }
}

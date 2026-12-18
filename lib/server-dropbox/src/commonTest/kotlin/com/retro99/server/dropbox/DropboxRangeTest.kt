package com.retro99.server.dropbox

import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class DropboxRangeTest {
    private val delays = mutableListOf<Long>()
    private val file = ByteArray(1000) { it.toByte() }

    private fun api(answer: io.ktor.client.engine.mock.MockRequestHandleScope.(io.ktor.client.request.HttpRequestData) -> io.ktor.client.request.HttpResponseData): Pair<DropboxApi, FakeDropbox> {
        val fake = FakeDropbox { req, n ->
            if (req.route == "/oauth2/token") json("""{"access_token":"AT-$n","token_type":"bearer","expires_in":14400}""") else answer(req)
        }
        val config = DropboxConfiguration(TEST_KEY)
        return DropboxApi(config, DropboxTokens(DropboxOAuth(config, fake.client), "RT-1") { 0L }, fake.client) { delays += it } to fake
    }

    private fun partial(from: Int, to: Int, total: Int = 1000) =
        headersOf(HttpHeaders.ContentRange, "bytes $from-$to/$total")

    @Test
    fun `a 206 with the asked bytes is returned and the request carried the Range header`() = runTest {
        val (api, fake) = api { respond(file.copyOfRange(100, 200), HttpStatusCode.PartialContent, partial(100, 199)) }
        assertContentEquals(file.copyOfRange(100, 200), api.readRange("id:A", 100, 199))
        assertEquals("bytes=100-199", fake.requests.last().headers[HttpHeaders.Range])
    }

    @Test
    fun `a range past the end may be answered shorter when the end is the end of the file`() = runTest {
        val (api, _) = api { respond(file.copyOfRange(900, 1000), HttpStatusCode.PartialContent, partial(900, 999)) }
        assertEquals(100, api.readRange("id:A", 900, 1999).size)
    }

    @Test
    fun `a 206 whose Content-Range names other bytes is refused`() = runTest {
        val (api, _) = api { respond(file.copyOfRange(0, 100), HttpStatusCode.PartialContent, partial(0, 99)) }
        assertFailsWith<DropboxException.Http> { api.readRange("id:A", 100, 199) }
    }

    @Test
    fun `a 206 without a Content-Range is refused`() = runTest {
        val (api, _) = api { respond(file.copyOfRange(100, 200), HttpStatusCode.PartialContent) }
        assertFailsWith<DropboxException.Http> { api.readRange("id:A", 100, 199) }
    }

    @Test
    fun `a 206 with fewer bytes than its Content-Range says is refused`() = runTest {
        val (api, _) = api { respond(file.copyOfRange(100, 150), HttpStatusCode.PartialContent, partial(100, 199)) }
        assertFailsWith<DropboxException.Http> { api.readRange("id:A", 100, 199) }
    }

    @Test
    fun `a 206 with more bytes than asked is refused`() = runTest {
        val (api, _) = api { respond(file.copyOfRange(100, 300), HttpStatusCode.PartialContent, partial(100, 199)) }
        assertFailsWith<DropboxException.Http> { api.readRange("id:A", 100, 199) }
    }

    @Test
    fun `a 200 to a ranged request that does not start at zero means Range is ignored`() = runTest {
        val (api, _) = api { respond(file, HttpStatusCode.OK, headersOf(HttpHeaders.ContentLength, "1000")) }
        assertFailsWith<DropboxException.RangeUnsupported> { api.readRange("id:A", 100, 199) }
    }

    @Test
    fun `a 200 with the whole file is refused when it is more than was asked`() = runTest {
        val (api, _) = api { respond(file, HttpStatusCode.OK, headersOf(HttpHeaders.ContentLength, "1000")) }
        assertFailsWith<DropboxException.RangeUnsupported> { api.readRange("id:A", 0, 99) }
    }

    @Test
    fun `a 200 with the whole file is taken when the file is no bigger than the ask`() = runTest {
        val (api, _) = api { respond(file, HttpStatusCode.OK, headersOf(HttpHeaders.ContentLength, "1000")) }
        assertContentEquals(file, api.readRange("id:A", 0, 65_535))
    }

    @Test
    fun `a 200 with no length is refused`() = runTest {
        val (api, _) = api { respond(file, HttpStatusCode.OK) }
        assertFailsWith<DropboxException.RangeUnsupported> { api.readRange("id:A", 0, 65_535) }
    }

    @Test
    fun `a 429 stops at once with the time Dropbox named and does not wait`() = runTest {
        val (api, fake) = api { respond("", HttpStatusCode.TooManyRequests, headersOf(HttpHeaders.RetryAfter, "7")) }
        val error = assertFailsWith<DropboxException.RateLimited> { api.readRange("id:A", 0, 99) }
        assertEquals(7_000L, error.retryAfterMs)
        assertTrue(delays.isEmpty())
        assertEquals(1, fake.requests.count { it.route != "/oauth2/token" })
    }

    @Test
    fun `a 416 is an error of that book`() = runTest {
        val (api, _) = api { respond("", HttpStatusCode.RequestedRangeNotSatisfiable) }
        assertEquals(416, assertFailsWith<DropboxException.Http> { api.readRange("id:A", 5000, 6000) }.status)
    }
}

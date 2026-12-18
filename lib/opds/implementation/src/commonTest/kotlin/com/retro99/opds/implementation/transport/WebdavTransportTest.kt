package com.retro99.opds.implementation.transport

import com.retro99.opds.api.*
import io.ktor.client.engine.mock.*
import io.ktor.http.*
import io.ktor.http.content.TextContent
import kotlinx.coroutines.test.runTest
import kotlin.test.*

/** What the transport does with PROPFIND: its method, body and Depth header, and where the account may go. */
class WebdavTransportTest {
    private val base = "https://cloud.example/dav/files/rok"
    private val basic = OpdsCredentials.Basic("rok", "pw")
    private val auth = "Basic cm9rOnB3"
    private fun propfind(url: String = base, localHttp: Boolean = false, http: Boolean = false, publicCatalogue: Boolean = false) = OpdsRequest(
        url = url, credentials = basic, allowCleartext = http, method = "PROPFIND", body = "<propfind/>",
        extraHeaders = mapOf("Depth" to "1"), passwordOverLocalHttp = localHttp, refuseLocalNetworkFromPublic = publicCatalogue,
    )
    private fun failure(result: OpdsFetchResult) = (result as OpdsFetchResult.Failure).error
    private fun bodyOf(request: io.ktor.client.request.HttpRequestData) = (request.body as? TextContent)?.text

    @Test fun a_301_on_the_same_origin_keeps_method_body_depth_and_account() = runTest {
        val engine = MockEngine { request ->
            if (request.url.encodedPath == "/dav/files/rok") respond("", HttpStatusCode.MovedPermanently, headersOf(HttpHeaders.Location, "/dav/files/rok/"))
            else respond("done")
        }
        val transport = KtorOpdsTransport(engine, base)
        assertEquals("$base/", (transport.fetch(propfind()) as OpdsFetchResult.Response).effectiveUrl)
        assertEquals(2, engine.requestHistory.size)
        for (request in engine.requestHistory) {
            assertEquals("PROPFIND", request.method.value)
            assertEquals("<propfind/>", bodyOf(request))
            assertEquals("1", request.headers["Depth"])
            assertEquals(auth, request.headers[HttpHeaders.Authorization])
        }
        transport.close()
    }

    @Test fun a_redirect_to_another_origin_keeps_the_method_but_not_depth_or_account() = runTest {
        var hop = 0
        val engine = MockEngine { if (hop++ == 0) respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, "https://other.example/dav/")) else respond("done") }
        val transport = KtorOpdsTransport(engine, base)
        assertIs<OpdsFetchResult.Response>(transport.fetch(propfind()))
        val last = engine.requestHistory.last()
        assertEquals("other.example", last.url.host)
        assertEquals("PROPFIND", last.method.value)
        assertNull(last.headers["Depth"])
        assertNull(last.headers[HttpHeaders.Authorization])
        transport.close()
    }

    @Test fun a_303_is_followed_with_a_plain_get_and_no_body() = runTest {
        var hop = 0
        val engine = MockEngine { if (hop++ == 0) respond("", HttpStatusCode.SeeOther, headersOf(HttpHeaders.Location, "/dav/files/rok/list")) else respond("done") }
        val transport = KtorOpdsTransport(engine, base)
        assertIs<OpdsFetchResult.Response>(transport.fetch(propfind()))
        val second = engine.requestHistory.last()
        assertEquals("GET", second.method.value)
        assertNull(bodyOf(second))
        transport.close()
    }

    @Test fun a_redirect_from_https_to_plain_http_is_refused_even_on_the_local_network() = runTest {
        val engine = MockEngine { respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, "http://192.168.1.5/dav/")) }
        val transport = KtorOpdsTransport(engine, base)
        assertEquals(OpdsTransportError.Code.REDIRECT_SCHEME_DOWNGRADE, failure(transport.fetch(propfind())).code)
        assertEquals(1, engine.requestHistory.size)
        transport.close()
    }

    @Test fun a_local_http_server_gets_the_account_but_a_redirect_to_another_local_name_does_not() = runTest {
        var hop = 0
        val engine = MockEngine { if (hop++ == 0) respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, "http://evil.local/dav/")) else respond("done") }
        val transport = KtorOpdsTransport(engine, "http://nas.local/dav/")
        assertIs<OpdsFetchResult.Response>(transport.fetch(propfind("http://nas.local/dav/", localHttp = true, http = true)))
        assertEquals(auth, engine.requestHistory.first().headers[HttpHeaders.Authorization])
        assertNull(engine.requestHistory.last().headers[HttpHeaders.Authorization])
        assertNull(engine.requestHistory.last().headers["Depth"])
        transport.close()
    }

    @Test fun a_public_host_over_plain_http_never_gets_the_account() = runTest {
        val engine = MockEngine { fail("no request may carry the account over plain http to a public host") }
        val transport = KtorOpdsTransport(engine, "http://files.example.org/dav/")
        assertEquals(OpdsTransportError.Code.PASSWORD_OVER_HTTP, failure(transport.fetch(propfind("http://files.example.org/dav/", localHttp = true, http = true))).code)
        transport.close()
    }

    @Test fun a_public_server_cannot_send_the_phone_to_a_home_network_address() = runTest {
        val engine = MockEngine { respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, "https://192.168.1.1/dav/")) }
        val transport = KtorOpdsTransport(engine, base)
        assertEquals(OpdsTransportError.Code.LOCAL_NETWORK_NOT_ALLOWED, failure(transport.fetch(propfind(publicCatalogue = true))).code)
        assertEquals(1, engine.requestHistory.size)
        transport.close()
    }
}

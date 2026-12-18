package com.retro99.network.implementation

import com.retro99.server.api.NoServerAccess
import com.retro99.server.api.RequestAccess
import com.retro99.server.api.ServerAccess
import com.retro99.server.api.ServerConfig
import com.retro99.server.api.ServerHeader
import com.retro99.server.api.ServerType
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.HttpClientEngineFactory
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockEngineConfig
import io.ktor.client.engine.mock.MockRequestHandler
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlinx.io.IOException
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

/** Pins what the access plugin does to requests: which headers go where, the local address, redirects. */
class ServerAccessPluginTest {
    private val secret = ServerHeader("CF-Access-Client-Secret", "s3cret")

    /** Headers for books.example, the local address http://192.168.1.10:13378 used while [localUp]. */
    private class FakeAccess(val headers: List<ServerHeader>, var localUp: Boolean) : ServerAccess {
        val localFailures = mutableListOf<String>()
        override suspend fun forRequest(url: String): RequestAccess = when {
            url.startsWith("https://books.example") ->
                if (localUp) RequestAccess("http://192.168.1.10:13378" + url.removePrefix("https://books.example"), emptyList(), localOf = "s1", mainUrl = url, mainHeaders = headers)
                else RequestAccess(url, headers)
            url.startsWith("http://192.168.1.10:13378") -> RequestAccess(url)
            else -> RequestAccess(url)
        }
        override fun localFailed(serverId: String) { localFailures += serverId }
    }

    private fun client(access: ServerAccess, handler: MockRequestHandler) =
        HttpClientProvider(MockFactory(handler), Json, access).provide()

    @Test fun headers_go_to_the_servers_own_address_only() = runTest {
        val seen = mutableMapOf<String, String?>()
        val client = client(FakeAccess(listOf(secret), localUp = false)) { request ->
            seen[request.url.host] = request.headers[secret.name]
            respond("ok")
        }
        client.get("https://books.example/api/me")
        client.get("https://cdn.example/x.jpg")
        assertEquals("s3cret", seen["books.example"])
        assertNull(seen["cdn.example"])
    }

    @Test fun a_redirect_to_another_host_does_not_carry_the_headers() = runTest {
        val seen = mutableMapOf<String, String?>()
        val client = client(FakeAccess(listOf(secret), localUp = false)) { request ->
            seen[request.url.host] = request.headers[secret.name]
            if (request.url.host == "books.example") respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, "https://evil.example/x"))
            else respond("ok")
        }
        client.get("https://books.example/api/me")
        assertEquals("s3cret", seen["books.example"])
        assertNull(seen["evil.example"])
    }

    @Test fun a_redirect_inside_the_server_keeps_them() = runTest {
        val seen = mutableListOf<String?>()
        val client = client(FakeAccess(listOf(secret), localUp = false)) { request ->
            seen += request.headers[secret.name]
            if (request.url.encodedPath == "/old") respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, "https://books.example/new"))
            else respond("ok")
        }
        client.get("https://books.example/old")
        assertEquals(listOf<String?>("s3cret", "s3cret"), seen)
    }

    @Test fun a_request_to_the_main_address_goes_to_the_local_one_while_it_answers_without_the_headers() = runTest {
        val urls = mutableListOf<String>()
        val client = client(FakeAccess(listOf(secret), localUp = true)) { request ->
            urls += request.url.toString()
            assertNull(request.headers[secret.name])
            respond("ok")
        }
        client.get("https://books.example/api/items?limit=2")
        assertEquals(listOf("http://192.168.1.10:13378/api/items?limit=2"), urls)
    }

    @Test fun a_get_that_loses_the_local_address_is_sent_again_to_the_main_one_with_the_headers() = runTest {
        val access = FakeAccess(listOf(secret), localUp = true)
        val urls = mutableListOf<String>()
        val client = client(access) { request ->
            urls += request.url.toString() + " " + request.headers[secret.name]
            if (request.url.host == "192.168.1.10") throw IOException("Failed to connect to /192.168.1.10:13378")
            respond("ok")
        }
        assertEquals(HttpStatusCode.OK, client.get("https://books.example/api/me").status)
        assertEquals(listOf("http://192.168.1.10:13378/api/me null", "https://books.example/api/me s3cret"), urls)
        assertEquals(listOf("s1"), access.localFailures)
    }

    // Progress writes (ABS PATCH, KOReader PUT) carry an absolute position, so sending one twice is harmless.
    @Test fun a_put_with_a_small_body_that_cannot_connect_to_the_local_address_is_sent_again_to_the_main_one() = runTest {
        val access = FakeAccess(emptyList(), localUp = true)
        val urls = mutableListOf<String>()
        val client = client(access) { request ->
            urls += request.url.toString()
            if (request.url.host == "192.168.1.10") throw IOException("Failed to connect to /192.168.1.10:13378")
            respond("ok")
        }
        assertEquals(HttpStatusCode.OK, client.put("https://books.example/api/progress") { setBody("""{"position":12}""") }.status)
        assertEquals(listOf("http://192.168.1.10:13378/api/progress", "https://books.example/api/progress"), urls)
        assertEquals(listOf("s1"), access.localFailures)
    }

    @Test fun a_post_that_could_not_connect_to_the_local_address_is_sent_to_the_main_one() = runTest {
        val access = FakeAccess(emptyList(), localUp = true)
        val urls = mutableListOf<String>()
        val client = client(access) { request ->
            urls += request.url.toString()
            if (request.url.host == "192.168.1.10") throw IOException("Failed to connect to /192.168.1.10:13378")
            respond("ok")
        }
        client.post("https://books.example/api/progress") { setBody("""{"position":12}""") }
        assertEquals(listOf("http://192.168.1.10:13378/api/progress", "https://books.example/api/progress"), urls)
        assertEquals(listOf("s1"), access.localFailures)
    }

    @Test fun a_post_that_lost_the_connection_after_it_was_made_is_never_sent_again() = runTest {
        val access = FakeAccess(emptyList(), localUp = true)
        val urls = mutableListOf<String>()
        val client = client(access) { request ->
            urls += request.url.toString()
            throw IOException("Connection reset by peer")
        }
        assertFailsWith<IOException> { client.post("https://books.example/api/progress") { setBody("""{"position":12}""") } }
        assertEquals(listOf("http://192.168.1.10:13378/api/progress"), urls)
    }

    @Test fun a_timeout_is_not_sent_again_because_the_request_may_have_reached_the_server() = runTest {
        val access = FakeAccess(emptyList(), localUp = true)
        val urls = mutableListOf<String>()
        val client = client(access) { request ->
            urls += request.url.toString()
            throw io.ktor.client.network.sockets.SocketTimeoutException("Socket timeout has expired")
        }
        assertFailsWith<io.ktor.client.network.sockets.SocketTimeoutException> { client.get("https://books.example/api/me") }
        assertEquals(1, urls.size)
        assertEquals(listOf("s1"), access.localFailures)
    }

    @Test fun a_request_timeout_is_not_sent_again_either() = runTest {
        val access = FakeAccess(emptyList(), localUp = true)
        val urls = mutableListOf<String>()
        val client = client(access) { request ->
            urls += request.url.toString()
            throw io.ktor.client.plugins.HttpRequestTimeoutException("http://192.168.1.10:13378/api/me", 1500)
        }
        assertFailsWith<io.ktor.client.plugins.HttpRequestTimeoutException> { client.get("https://books.example/api/me") }
        assertEquals(1, urls.size)
    }

    @Test fun a_connection_that_drops_after_it_was_made_is_not_sent_again() = runTest {
        val access = FakeAccess(emptyList(), localUp = true)
        val urls = mutableListOf<String>()
        val client = client(access) { request ->
            urls += request.url.toString()
            throw IOException("Connection reset by peer")
        }
        assertFailsWith<IOException> { client.get("https://books.example/api/me") }
        assertEquals(1, urls.size)
    }

    @Test fun a_body_that_cannot_be_sent_twice_is_not_repeated() = runTest {
        val access = FakeAccess(emptyList(), localUp = true)
        val urls = mutableListOf<String>()
        val client = client(access) { request ->
            urls += request.url.toString()
            throw IOException("Failed to connect to /192.168.1.10:13378")
        }
        assertFailsWith<IOException> {
            client.post("https://books.example/api/upload") {
                setBody(object : io.ktor.http.content.OutgoingContent.ReadChannelContent() { override fun readFrom() = io.ktor.utils.io.ByteReadChannel(ByteArray(8)) })
            }
        }
        assertEquals(1, urls.size)
        assertEquals(listOf("s1"), access.localFailures)
    }

    @Test fun a_failure_that_is_not_the_network_is_not_blamed_on_the_local_address() = runTest {
        val access = FakeAccess(emptyList(), localUp = true)
        val client = client(access) { throw IllegalStateException("bug") }
        assertFailsWith<IllegalStateException> { client.get("https://books.example/api/me") }
        assertEquals(emptyList(), access.localFailures)
    }

    @Test fun without_access_a_request_is_left_alone() = runTest {
        val seen = mutableListOf<Pair<String, String?>>()
        val client = client(NoServerAccess) { request -> seen += request.url.toString() to request.headers[secret.name]; respond("ok") }
        client.get("https://books.example/x")
        assertEquals(listOf<Pair<String, String?>>("https://books.example/x" to null), seen)
    }

    private class MockFactory(private val handler: MockRequestHandler) : HttpClientEngineFactory<MockEngineConfig> {
        override fun create(block: MockEngineConfig.() -> Unit): HttpClientEngine =
            MockEngine(MockEngineConfig().apply(block).apply { addHandler(handler) })
    }
}

package com.retro99.opds.implementation.transport

import com.retro99.opds.api.OpdsCredentials
import com.retro99.opds.api.OpdsFetchResult
import com.retro99.opds.api.OpdsRequest
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import kotlinx.coroutines.test.runTest
import kotlinx.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

/** The person's headers go to the catalogue's main address only; the local address never sees them. */
class OpdsRoutingTest {
    private val root = "https://catalogue.example.org/opds"
    private val local = "http://192.168.1.10:8080/opds"
    private val headers = listOf("CF-Access-Client-Secret" to "s3cret")

    private fun routing(localUp: Boolean, failures: MutableList<Unit>): suspend (String) -> OpdsRouted = { url ->
        if (localUp && url.startsWith(root)) OpdsRouted(local + url.removePrefix(root), emptyList(), movedToLocal = true, mainHeaders = headers, localFailed = { failures += Unit })
        else OpdsRouted(url, headers)
    }

    @Test fun the_local_address_gets_no_headers_and_the_main_address_does() = runTest {
        val seen = mutableListOf<Pair<String, String?>>()
        val engine = MockEngine { request -> seen += request.url.toString() to request.headers["CF-Access-Client-Secret"]; respond("feed") }
        val up = KtorOpdsTransport(engine, root, localRoot = local, routing = routing(true, mutableListOf()))
        assertIs<OpdsFetchResult.Response>(up.fetch(OpdsRequest(root, credentials = OpdsCredentials.Anonymous, allowCleartext = true)))
        val down = KtorOpdsTransport(engine, root, localRoot = local, routing = routing(false, mutableListOf()))
        assertIs<OpdsFetchResult.Response>(down.fetch(OpdsRequest(root, credentials = OpdsCredentials.Anonymous)))
        assertEquals(listOf<Pair<String, String?>>(local to null, root to "s3cret"), seen)
    }

    @Test fun a_local_address_that_fails_falls_back_to_the_main_one_with_the_headers() = runTest {
        val seen = mutableListOf<Pair<String, String?>>()
        val failures = mutableListOf<Unit>()
        val engine = MockEngine { request ->
            seen += request.url.toString() to request.headers["CF-Access-Client-Secret"]
            if (request.url.host == "192.168.1.10") throw IOException("Failed to connect to /192.168.1.10:8080")
            respond("feed")
        }
        val transport = KtorOpdsTransport(engine, root, localRoot = local, routing = routing(true, failures))
        assertIs<OpdsFetchResult.Response>(transport.fetch(OpdsRequest(root, credentials = OpdsCredentials.Anonymous, allowCleartext = true)))
        assertEquals(listOf<Pair<String, String?>>(local to null, root to "s3cret"), seen)
        assertEquals(1, failures.size)
        assertNull(seen.first().second)
    }

    // The local root is trusted only for a request that the local-address rules actually moved there.
    @Test fun a_request_that_was_not_moved_to_the_local_root_gets_no_headers_there() = runTest {
        val seen = mutableListOf<Pair<String, String?>>()
        val engine = MockEngine { request -> seen += request.url.toString() to request.headers["CF-Access-Client-Secret"]; respond("feed") }
        val transport = KtorOpdsTransport(engine, root, localRoot = local, routing = { OpdsRouted(it, headers) })
        assertIs<OpdsFetchResult.Response>(transport.fetch(OpdsRequest("$local/feed", credentials = OpdsCredentials.Anonymous, allowCleartext = true)))
        assertEquals(listOf<Pair<String, String?>>("$local/feed" to null), seen)
    }

    @Test fun a_password_is_not_sent_to_a_local_root_the_request_was_not_moved_to() = runTest {
        val secureLocal = "https://192.168.1.10:8443/opds"
        val seen = mutableListOf<String?>()
        val engine = MockEngine { request -> seen += request.headers["Authorization"]; respond("feed") }
        val transport = KtorOpdsTransport(engine, root, localRoot = secureLocal, routing = { OpdsRouted(it, headers) })
        assertIs<OpdsFetchResult.Response>(transport.fetch(OpdsRequest("$secureLocal/feed", credentials = OpdsCredentials.Basic("u", "p"))))
        assertEquals(listOf<String?>(null), seen)
    }
}

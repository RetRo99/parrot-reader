package com.retro99.network.implementation

import com.retro99.analytics.testing.RecordingAnalytics
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respondOk
import kotlin.test.Test
import retro99.network.api.QueryParamsScope
import kotlin.test.assertEquals

/** Every library API call's URL comes from buildUrl: a server under a sub-path keeps it. */
class KtorNetworkClientBuildUrlTest {

    private fun urlFor(base: String, path: String, query: QueryParamsScope.() -> Unit = {}): String =
        KtorNetworkClient(HttpClient(MockEngine { respondOk() }), { base }, RecordingAnalytics()).buildUrl(path, query)

    @Test
    fun `a bare host gives the same URLs as before`() {
        assertEquals("http://10.0.2.2:13378/api/libraries", urlFor("http://10.0.2.2:13378", "/api/libraries"))
        assertEquals("https://books.example/api/libraries", urlFor("https://books.example/", "/api/libraries"))
        assertEquals("https://books.example/api/items/a%20b", urlFor("https://books.example", "/api/items/a b"))
    }

    @Test
    fun `a base with a path keeps it`() {
        assertEquals("http://host:8080/abs/api/libraries", urlFor("http://host:8080/abs", "/api/libraries"))
        assertEquals("http://host:8080/abs/api/libraries", urlFor("http://host:8080/abs/", "/api/libraries"))
        assertEquals("http://host:8080/abs/api/libraries", urlFor("http://host:8080/abs", "api/libraries"))
    }

    @Test
    fun `query parameters follow the joined path`() {
        assertEquals(
            "http://host/abs/api/items?limit=5&tag=a&tag=b",
            urlFor("http://host/abs", "/api/items") {
                "limit" to 5
                "tag" toStrList listOf("a", "b")
                "none" to (null as String?)
            },
        )
    }
}

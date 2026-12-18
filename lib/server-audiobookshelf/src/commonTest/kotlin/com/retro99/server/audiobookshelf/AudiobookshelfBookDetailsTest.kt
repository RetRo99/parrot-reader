package com.retro99.server.audiobookshelf

import com.github.michaelbull.result.getError
import com.retro99.analytics.api.Analytics
import com.retro99.analytics.api.AnalyticsEvent
import com.retro99.base.result.AppError
import com.retro99.network.implementation.KtorNetworkClient
import com.retro99.server.api.DetailsEditPermission
import com.retro99.server.api.ServerBookDetailsEdit
import com.retro99.server.api.ServerBookSeries
import com.retro99.server.api.ServerCoverUpload
import com.retro99.server.api.ServerNetworkClient
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.test.runTest
import kotlinx.io.IOException
import kotlinx.serialization.json.Json
import retro99.network.api.NetworkClient
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AudiobookshelfBookDetailsTest {

    private object NoAnalytics : Analytics {
        @Deprecated("test", level = DeprecationLevel.HIDDEN)
        override fun logException(throwable: Throwable, message: String?) = Unit
        override fun logEvent(event: AnalyticsEvent) = Unit
        override fun setUserId(userId: String?) = Unit
    }

    private val requests = mutableListOf<Pair<HttpRequestData, String>>()

    private fun client(answer: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData): ServerNetworkClient {
        val http = HttpClient(MockEngine { request ->
            requests += request to request.body.toByteArray().decodeToString()
            answer(request)
        }) { install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) } }
        val ktor = KtorNetworkClient(http, { "http://abs.test" }, NoAnalytics)
        return object : ServerNetworkClient, NetworkClient by ktor {
            override val serverId = "abs-1"
            override val baseUrl = "http://abs.test"
        }
    }

    private fun MockRequestHandleScope.json(body: String, status: HttpStatusCode = HttpStatusCode.OK) =
        respond(body, status, headersOf(HttpHeaders.ContentType, "application/json"))

    @Test
    fun `the cover goes first and then one PATCH of the changed metadata`() = runTest {
        val client = client { json("{}") }
        val result = client.saveAudiobookshelfDetails(
            "li-1",
            ServerBookDetailsEdit(
                title = "New",
                authors = listOf("Ann Lee", "Bo Ray"),
                series = listOf(ServerBookSeries(null, "Saga", 2.5f)),
                description = "About",
                cover = ServerCoverUpload(byteArrayOf(9, 9), "image/jpeg"),
            ),
        )

        assertNull(result.getError())
        val (cover, coverBody) = requests[0]
        assertEquals(HttpMethod.Post, cover.method)
        assertEquals("/api/items/li-1/cover", cover.url.encodedPath)
        assertTrue(cover.body.contentType.toString().startsWith("multipart/form-data"))
        assertTrue("name=\"cover\"; filename=\"cover.jpeg\"" in coverBody)
        val (patch, patchBody) = requests[1]
        assertEquals(HttpMethod.Patch, patch.method)
        assertEquals("/api/items/li-1/media", patch.url.encodedPath)
        assertEquals(
            """{"metadata":{"title":"New","authors":[{"name":"Ann Lee"},{"name":"Bo Ray"}],"series":[{"name":"Saga","sequence":"2.5"}],"description":"About"}}""",
            patchBody,
        )
    }

    @Test
    fun `only what changed is sent and a cleared series is an empty list`() = runTest {
        client { json("{}") }.saveAudiobookshelfDetails("li-1", ServerBookDetailsEdit(series = emptyList(), description = ""))
        assertEquals("""{"metadata":{"series":[],"description":null}}""", requests.single().second)
    }

    @Test
    fun `a refused cover leaves the metadata unsent`() = runTest {
        val error = client { json("{}", HttpStatusCode.Forbidden) }
            .saveAudiobookshelfDetails("li-1", ServerBookDetailsEdit(title = "x", cover = ServerCoverUpload(byteArrayOf(1), "image/png")))
            .getError()
        assertTrue(error != null && error !is AppError.NetworkError)
        assertEquals(1, requests.size)
    }

    @Test
    fun `offline is a network error`() = runTest {
        val error = client { throw IOException("no route") }.saveAudiobookshelfDetails("li-1", ServerBookDetailsEdit(title = "x")).getError()
        assertIs<AppError.NetworkError>(error)
    }

    @Test
    fun `permission is canUpdate - root and admin or the update permission`() = runTest {
        suspend fun permission(me: String) = client { json(me) }.audiobookshelfEditPermission()
        assertEquals(DetailsEditPermission.Allowed, permission("""{"type":"root","permissions":{"update":false}}"""))
        assertEquals(DetailsEditPermission.Allowed, permission("""{"type":"admin"}"""))
        assertEquals(DetailsEditPermission.Allowed, permission("""{"type":"user","permissions":{"download":true,"update":true}}"""))
        assertEquals(DetailsEditPermission.Missing, permission("""{"type":"user","permissions":{"download":true,"update":false}}"""))
        assertEquals(DetailsEditPermission.Unknown, permission("""{"type":"user"}"""))
        assertEquals(DetailsEditPermission.Unknown, client { throw IOException("offline") }.audiobookshelfEditPermission())
        assertEquals("/api/me", requests.first().first.url.encodedPath)
    }
}

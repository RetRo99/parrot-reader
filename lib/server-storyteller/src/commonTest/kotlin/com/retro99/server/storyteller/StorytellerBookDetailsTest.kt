package com.retro99.server.storyteller

import com.github.michaelbull.result.getError
import com.retro99.analytics.api.Analytics
import com.retro99.analytics.api.AnalyticsEvent
import com.retro99.base.result.AppError
import com.retro99.network.implementation.KtorNetworkClient
import com.retro99.server.api.DetailsEditPermission
import com.retro99.server.api.ServerBook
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
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StorytellerBookDetailsTest {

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
        val ktor = KtorNetworkClient(http, { "http://storyteller.test" }, NoAnalytics)
        return object : ServerNetworkClient, NetworkClient by ktor {
            override val serverId = "st-1"
            override val baseUrl = "http://storyteller.test"
        }
    }

    private fun MockRequestHandleScope.json(body: String, status: HttpStatusCode = HttpStatusCode.OK) =
        respond(body, status, headersOf(HttpHeaders.ContentType, "application/json"))

    private val book = ServerBook(
        uuid = "b-1", serverId = "st-1", title = "Old", description = null, coverUrl = null,
        authors = listOf("Old Author"), narrators = listOf("Nia Reader"), series = emptyList(), tags = emptyList(),
        hasEbook = true, hasAudiobook = false, hasReadaloud = false,
    )

    @Test
    fun `a save is one multipart PUT naming each changed field and values as JSON`() = runTest {
        val client = client { json("{}") }
        val result = client.saveStorytellerDetails(
            "b-1",
            ServerBookDetailsEdit(
                title = "New \"Title\"",
                authors = listOf("Ann Lee", "Bo Ray"),
                series = listOf(ServerBookSeries(null, "Saga", 2f)),
                description = "",
                cover = ServerCoverUpload(byteArrayOf(1, 2, 3), "image/png"),
            ),
            cached = book,
        )

        assertNull(result.getError())
        val (request, body) = requests.single()
        assertEquals(HttpMethod.Put, request.method)
        assertEquals("/api/v2/books/b-1", request.url.encodedPath)
        assertTrue(request.body.contentType.toString().startsWith("multipart/form-data"))
        fun values(name: String) = Regex("""name="$name"\r\n(?:[^\r\n]+\r\n)*\r\n([^\r\n]*)""").findAll(body).map { it.groupValues[1] }.toList()
        assertEquals(listOf("title", "description", "creators", "authors", "narrators", "series"), values("fields"))
        assertEquals(listOf("\"New \\\"Title\\\"\""), values("title"))
        assertEquals(listOf("null"), values("description"))
        assertEquals(listOf("\"Ann Lee\"", "\"Bo Ray\""), values("authors"))
        // Authors replace every creator, so the narrators go along unchanged.
        assertEquals(listOf("\"Nia Reader\""), values("narrators"))
        assertEquals(listOf("""{"name":"Saga","featured":true,"position":2.0}"""), values("series"))
        assertTrue(body.contains("name=\"textCover\"; filename=\"cover.png\""))
        assertTrue("audioCover" !in body, "an ebook-only book gets only the text cover")
    }

    @Test
    fun `only what changed is named`() = runTest {
        val client = client { json("{}") }
        client.saveStorytellerDetails("b-1", ServerBookDetailsEdit(title = "Only title"), cached = book)
        val body = requests.single().second
        assertTrue("name=\"fields\"" in body, "Storyteller only parses quoted names")
        assertFalse("name=fields" in body)
        assertTrue("authors" !in body && "series" !in body && "description" !in body && "Cover" !in body)
    }

    @Test
    fun `a refusal and a lost connection come back as errors`() = runTest {
        val refused = client { json("""{"message":"forbidden"}""", HttpStatusCode.Forbidden) }
            .saveStorytellerDetails("b-1", ServerBookDetailsEdit(title = "x"), cached = book).getError()
        assertIs<AppError>(refused)
        assertTrue(refused !is AppError.NetworkError)
        val offline = client { throw IOException("no route") }
            .saveStorytellerDetails("b-1", ServerBookDetailsEdit(title = "x"), cached = book).getError()
        assertIs<AppError.NetworkError>(offline)
    }

    @Test
    fun `permission comes from bookUpdate on the current user`() = runTest {
        assertEquals(DetailsEditPermission.Allowed,
            client { json("""{"username":"a","permissions":{"bookRead":true,"bookUpdate":true}}""") }.storytellerEditPermission())
        assertEquals(DetailsEditPermission.Missing,
            client { json("""{"username":"a","permissions":{"bookRead":true,"bookUpdate":false}}""") }.storytellerEditPermission())
        assertEquals(DetailsEditPermission.Unknown,
            client { json("""{"username":"a"}""") }.storytellerEditPermission())
        assertEquals(DetailsEditPermission.Unknown,
            client { throw IOException("offline") }.storytellerEditPermission())
        assertEquals("/api/v2/user", requests.first().first.url.encodedPath)
    }
}

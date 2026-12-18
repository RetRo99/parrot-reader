package com.retro99.server.audiobookshelf

import com.github.michaelbull.result.Ok
import com.github.michaelbull.result.getOrElse
import com.retro99.base.result.AppResult
import com.retro99.base.result.CompletableResult
import com.retro99.server.api.ServerBook
import com.retro99.server.storyteller.source.ServerBooksLocalSource
import com.retro99.analytics.api.Analytics
import com.retro99.analytics.api.AnalyticsEvent
import com.retro99.network.implementation.KtorNetworkClient
import com.retro99.server.api.ServerNetworkClient
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.Json
import retro99.network.api.NetworkClient
import kotlin.test.Test
import kotlin.test.assertTrue

/** QA-BUG-0396: a library that fails to answer is an error, not a shelf without its books. */
class AudiobookshelfFailingLibraryTest {
    private object NoLocalBooks : ServerBooksLocalSource {
        override suspend fun getBooks(serverId: String): AppResult<List<ServerBook>?> = Ok(null)
        override suspend fun getBook(serverId: String, uuid: String): AppResult<ServerBook?> = Ok(null)
        override suspend fun saveBooks(serverId: String, books: List<ServerBook>): CompletableResult = Ok(Unit)
        override suspend fun saveBook(serverId: String, book: ServerBook): CompletableResult = Ok(Unit)
        override suspend fun clearCache(serverId: String): CompletableResult = Ok(Unit)
    }

    private object NoAnalytics : Analytics {
        @Deprecated("test", level = DeprecationLevel.HIDDEN)
        override fun logException(throwable: Throwable, message: String?) = Unit
        override fun logEvent(event: AnalyticsEvent) = Unit
        override fun setUserId(userId: String?) = Unit
    }

    private fun client(): ServerNetworkClient {
        val http = HttpClient(MockEngine { request ->
            val path = request.url.encodedPath
            when {
                path == "/api/libraries" -> respond("""{"libraries":[{"id":"lib1","name":"A"},{"id":"lib2","name":"B"}]}""", headers = headersOf(HttpHeaders.ContentType, "application/json"))
                path.startsWith("/api/libraries/lib2/") -> respond("boom", HttpStatusCode.InternalServerError)
                else -> respond("""{"results":[]}""", headers = headersOf(HttpHeaders.ContentType, "application/json"))
            }
        }) { install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) } }
        val ktor = KtorNetworkClient(http, { "http://abs.test" }, NoAnalytics)
        return object : ServerNetworkClient, NetworkClient by ktor {
            override val serverId = "abs-failing"
            override val baseUrl = "http://abs.test"
            override suspend fun downloadRequest(path: String, queryBuilder: retro99.network.api.QueryParamsScope.() -> Unit) =
                retro99.network.api.DownloadRequest(baseUrl + path, mapOf("Authorization" to "Bearer t"))
        }
    }

    @Test
    fun `one library that fails fails the whole fetch`() = runTest {
        val result = AudiobookshelfBooksRepository(client(), NoLocalBooks).searchBooks("q")
        assertTrue(result.isErr, result.toString())
    }
}

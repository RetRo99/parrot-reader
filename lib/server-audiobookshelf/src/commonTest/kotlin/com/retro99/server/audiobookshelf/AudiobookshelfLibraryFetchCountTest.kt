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
import kotlin.test.assertEquals

/** Several screens ask for the same server's books at once after sign-in: the server is asked once. */
class AudiobookshelfLibraryFetchCountTest {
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

    private val paths = mutableListOf<String>()
    // The engine answers on its own threads, so two requests can record at once: the list needs the lock.
    private val pathsLock = Mutex()

    // Every request waits here until a test opens it, after all callers have joined: the requests overlap for sure.
    private val gate = CompletableDeferred<Unit>()

    private var token = "t1"
    private var customHeader = "a"
    private var customName = "X-Custom"

    private fun client(id: String = "abs-1", tokenOf: () -> String = { token }): ServerNetworkClient {
        val http = HttpClient(MockEngine { request ->
            val path = request.url.encodedPath + (request.url.encodedQuery.takeIf { it.isNotEmpty() }?.let { "?$it" } ?: "")
            pathsLock.withLock { paths += path }
            gate.await() // a real server answers after a while: the other callers arrive meanwhile
            val body = when {
                request.url.encodedPath == "/api/libraries" -> """{"libraries":[{"id":"lib1","name":"Books"}]}"""
                request.url.encodedPath.endsWith("/series") -> """{"results":[]}"""
                else -> """{"results":[]}"""
            }
            respond(body, headers = headersOf(HttpHeaders.ContentType, "application/json"))
        }) { install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) } }
        val ktor = KtorNetworkClient(http, { "http://abs.test" }, NoAnalytics)
        return object : ServerNetworkClient, NetworkClient by ktor {
            override val serverId = id
            override val baseUrl = "http://abs.test"
            // As the real client: the address and the headers (token, custom) a request to `path` would carry.
            override suspend fun downloadRequest(path: String, queryBuilder: retro99.network.api.QueryParamsScope.() -> Unit) =
                retro99.network.api.DownloadRequest(baseUrl + path, mapOf("Authorization" to "Bearer ${tokenOf()}", customName to customHeader))
        }
    }

    @Test
    fun `books asked for by three screens and series cost one libraries request and one items request`() = runTest {
        val client = client()
        val books = AudiobookshelfBooksRepository(client, NoLocalBooks)
        val series = AudiobookshelfSeriesRepository(client)
        val calls = List(3) { async { books.searchBooks("q").getOrElse { emptyList() } } } + async { series.getSeries().first().getOrElse { emptyList() } }
        advanceUntilIdle() // every caller has joined or started its request
        gate.complete(Unit)
        calls.awaitAll()
        assertEquals(1, paths.count { it == "/api/libraries" }, paths.toString())
        assertEquals(1, paths.count { it.startsWith("/api/libraries/lib1/items") }, paths.toString())
    }

    private fun libraries() = paths.count { it == "/api/libraries" }

    @Test
    fun `two servers asked at once are asked separately`() = runTest {
        val a = AudiobookshelfBooksRepository(client("abs-1"), NoLocalBooks)
        val b = AudiobookshelfBooksRepository(client("abs-2"), NoLocalBooks)
        val calls = listOf(async { a.searchBooks("q") }, async { b.searchBooks("q") })
        advanceUntilIdle()
        gate.complete(Unit)
        calls.awaitAll()
        assertEquals(2, libraries(), paths.toString())
    }

    @Test
    fun `the same server with two tokens is asked twice`() = runTest {
        var current = "t1"
        val repo = AudiobookshelfBooksRepository(client(tokenOf = { current }), NoLocalBooks)
        val first = async { repo.searchBooks("q") }
        advanceUntilIdle()
        current = "t2" // signed in again while the first request is still running
        val second = async { repo.searchBooks("q") }
        advanceUntilIdle()
        gate.complete(Unit)
        listOf(first, second).awaitAll()
        assertEquals(2, libraries(), paths.toString())
    }

    @Test
    fun `a header changed while a request runs is not answered with the old request`() = runTest {
        val repo = AudiobookshelfBooksRepository(client(), NoLocalBooks)
        val first = async { repo.searchBooks("q") }
        advanceUntilIdle()
        customHeader = "b"
        val second = async { repo.searchBooks("q") }
        advanceUntilIdle()
        gate.complete(Unit)
        listOf(first, second).awaitAll()
        assertEquals(2, libraries(), paths.toString())
    }

    // "Aa" and "BB" have the same String.hashCode, so a Map.hashCode key would have shared these two.
    @Test
    fun `header sets whose hash codes collide are not shared`() = runTest {
        val repo = AudiobookshelfBooksRepository(client(), NoLocalBooks)
        customName = "Aa"
        val first = async { repo.searchBooks("q") }
        advanceUntilIdle()
        customName = "BB"
        val second = async { repo.searchBooks("q") }
        advanceUntilIdle()
        gate.complete(Unit)
        listOf(first, second).awaitAll()
        assertEquals(2, libraries(), paths.toString())
    }
}

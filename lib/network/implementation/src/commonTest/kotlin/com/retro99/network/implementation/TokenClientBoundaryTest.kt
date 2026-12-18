package com.retro99.network.implementation

import com.github.michaelbull.result.get
import com.github.michaelbull.result.getError
import com.retro99.analytics.testing.RecordingAnalytics
import com.retro99.base.result.AppError
import com.retro99.server.api.NoServerAccess
import com.retro99.server.api.ServerConfig
import com.retro99.server.api.ServerTokenProvider
import com.retro99.server.api.ServerType
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.HttpClientEngineFactory
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockEngineConfig
import io.ktor.client.engine.mock.MockRequestHandler
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import retro99.network.api.get
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

/** A real ServerNetworkClient (builder, Ktor client, token factory) with a token provider that may have no token. */
class TokenClientBoundaryTest {
    private class Tokens(var token: String?) : ServerTokenProvider {
        val rejected = mutableListOf<String>()
        override suspend fun getToken(serverId: String) = token
        override suspend fun refreshToken(serverId: String) = token
        override suspend fun rejectToken(serverId: String, token: String) { rejected += token }
    }

    private class Mock(private val handler: MockRequestHandler) : HttpClientEngineFactory<MockEngineConfig> {
        override fun create(block: MockEngineConfig.() -> Unit): HttpClientEngine =
            MockEngine(MockEngineConfig().apply(block).apply { addHandler(handler) })
    }

    private val server = ServerConfig("s1", "Story", ServerType.Storyteller, "https://books.example", addedAt = 0)

    private fun clientFor(tokens: Tokens, handler: MockRequestHandler) = TokenServerNetworkClientFactory(
        ServerType.Storyteller,
        ServerNetworkClientBuilder(ServerHttpClientFactory(HttpClientProvider(Mock(handler), Json, NoServerAccess)), RecordingAnalytics(), NoServerAccess),
        tokens,
    ).create(server)

    @Test fun a_request_with_no_token_is_not_sent_and_fails_as_an_auth_error() = runTest {
        var sent = 0
        val client = clientFor(Tokens(null)) { sent++; respond("ok", HttpStatusCode.OK) }
        val result = client.get<String>("/api/v2/books")
        assertIs<AppError.AuthError>(result.getError())
        assertEquals(0, sent)
    }

    @Test fun a_download_request_with_no_token_is_null_not_a_crash() = runTest {
        val client = clientFor(Tokens(null)) { respond("ok", HttpStatusCode.OK) }
        assertNull(client.downloadRequest("/api/v2/books/1/files"))
    }

    @Test fun the_token_is_read_again_for_each_request() = runTest {
        val seen = mutableListOf<String?>()
        val tokens = Tokens("one")
        val client = clientFor(tokens) { seen += it.headers[HttpHeaders.Authorization]; respond("ok", HttpStatusCode.OK) }
        client.get<String>("/a")
        tokens.token = "two"
        client.get<String>("/b")
        assertEquals(listOf<String?>("Bearer one", "Bearer two"), seen)
    }

    @Test fun a_401_to_a_request_that_carried_the_token_reports_that_token_as_rejected() = runTest {
        val tokens = Tokens("one")
        val client = clientFor(tokens) { respond("no", HttpStatusCode.Unauthorized) }
        val result = client.get<String>("/api/v2/books")
        assertIs<AppError.ApiError>(result.getError())
        assertEquals(listOf("one"), tokens.rejected.distinct())
    }

    @Test fun a_200_reports_nothing_rejected() = runTest {
        val tokens = Tokens("one")
        val client = clientFor(tokens) { respond("ok", HttpStatusCode.OK) }
        assertEquals("ok", client.get<String>("/a").get())
        assertEquals(emptyList<String>(), tokens.rejected)
    }
}

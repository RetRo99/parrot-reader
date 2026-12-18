package com.retro99.server.dropbox

import com.github.michaelbull.result.getError
import com.github.michaelbull.result.getOrThrow
import com.retro99.analytics.api.Analytics
import com.retro99.analytics.api.AnalyticsEvent
import com.retro99.base.result.AppError
import com.retro99.base.server.ServerType
import com.retro99.network.implementation.HttpClientProvider
import com.retro99.network.implementation.ServerHttpClientFactory
import com.retro99.network.implementation.ServerNetworkClientBuilder
import com.retro99.server.api.ServerConfig
import io.ktor.client.engine.HttpClientEngineFactory
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockEngineConfig
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import retro99.network.api.get
import retro99.network.api.post
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class DropboxNetworkClientTest {
    private object NoAnalytics : Analytics {
        @Deprecated("test", level = DeprecationLevel.HIDDEN)
        override fun logException(throwable: Throwable, message: String?) = Unit
        override fun logEvent(event: AnalyticsEvent) = Unit
        override fun setUserId(userId: String?) = Unit
    }

    private val seen = mutableListOf<String>()
    private var answer: () -> Pair<HttpStatusCode, String> = { HttpStatusCode.OK to "" }
    private var explode: Throwable? = null

    private val engine = object : HttpClientEngineFactory<MockEngineConfig> {
        override fun create(block: MockEngineConfig.() -> Unit) = MockEngine(
            MockEngineConfig().apply {
                addHandler { request ->
                    seen += request.method.value + " " + request.url
                    explode?.let { throw it }
                    val (status, body) = answer()
                    respond(body, status, headersOf(HttpHeaders.ContentType, "application/json"))
                }
                block()
            },
        )
    }

    private val config = ServerConfig("srv", "Dropbox", ServerType.Dropbox, "https://content.dropboxapi.com", 0L, instanceIds = listOf("dbid:acct"))

    private fun factory(token: String? = "AT-9") = DropboxNetworkClientFactory(
        ServerNetworkClientBuilder(ServerHttpClientFactory(HttpClientProvider(engine, Json, com.retro99.server.api.NoServerAccess)), NoAnalytics, com.retro99.server.api.NoServerAccess),
        DropboxAccessTokens { token },
        DropboxFileInspector(object : com.retro99.epub.api.EpubFileChecker {
            override suspend fun check(filePath: String) = com.retro99.epub.api.EpubFileCheck.Valid
        }),
    )

    private val arg = """{"path":"id:A1"}"""

    @Test
    fun `the download request is the exact URL the proof used with the bearer token`() = runTest {
        val client = factory().create(config)
        val request = client.downloadRequest("2/files/download") { "arg" to arg }!!
        assertEquals(DropboxApi.downloadUrl("id:A1"), request.url)
        assertEquals(mapOf("Authorization" to "Bearer AT-9"), request.headers)
        assertEquals("srv", client.serverId)
    }

    @Test
    fun `a failed download holds no id and no name in the error`() = runTest {
        answer = { HttpStatusCode.Conflict to """{"error_summary":"path/not_found/Alpha Secret.epub id:A1"}""" }
        val error = factory().create(config)
            .downloadFileToPath("2/files/download", "/dev/null/never", { "arg" to arg })
            .getError()!!
        assertClean(error)
        assertTrue(seen.single().startsWith("GET https://content.dropboxapi.com/2/files/download"))
    }

    @Test
    fun `an engine error that names the address holds no id in the error`() = runTest {
        explode = IllegalStateException("GET ${DropboxApi.downloadUrl("id:A1")} failed for Alpha Secret.epub")
        val error = factory().create(config)
            .downloadFileToPathWithProgress("2/files/download", "/dev/null/never", { _, _ -> }, { "arg" to arg })
            .getError()!!
        assertClean(error)
        assertIs<AppError.NetworkError>(error)
    }

    @Test
    fun `every write method is refused before it reaches the network`() = runTest {
        val client = factory().create(config)
        assertIs<AppError>((client.post<String>("2/files/delete_v2")).getError())
        assertIs<AppError>((client.get<String>("2/files/list_folder")).getError())
        assertIs<AppError>((client.postFormWithTypeInfo<String>("x", io.ktor.util.reflect.typeInfo<String>(), mapOf("a" to "b"))).getError())
        assertIs<AppError>((client.patchWithTypeInfo<String>("x", io.ktor.util.reflect.typeInfo<String>())).getError())
        assertIs<AppError>((client.deleteWithTypeInfo<String>("x", io.ktor.util.reflect.typeInfo<String>())).getError())
        assertIs<AppError>((client.multipartWithTypeInfo<String>(io.ktor.http.HttpMethod.Put, "x", io.ktor.util.reflect.typeInfo<String>(), emptyList())).getError())
        assertEquals(emptyList(), seen)
    }

    private fun assertClean(error: AppError) {
        val text = error.toString() + error.message.orEmpty() + (error.toThrowable().message.orEmpty()) +
            generateSequence(error.toThrowable()) { it.cause }.joinToString { it.toString() }
        listOf("Alpha", "A1", "id:", "path/not_found").forEach { secret ->
            assertFalse(text.contains(secret), "$secret in $text")
        }
    }
}

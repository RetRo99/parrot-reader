package com.retro99.saved.data.readwise

import kotlin.time.Clock
import com.retro99.base.network.parseRetryAfterMillis
import com.retro99.saved.domain.readwise.Readwise
import com.retro99.saved.domain.readwise.ReadwiseApi
import com.retro99.saved.domain.readwise.ReadwiseHighlight
import com.retro99.saved.domain.readwise.ReadwiseResult
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.client.plugins.timeout
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.content.TextContent
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single
import kotlin.coroutines.cancellation.CancellationException

/** Where Readwise is: readwise.io, except in a debug build pointed at a local mock. */
fun interface ReadwiseBaseUrl {
    fun get(): String
}

@Single(binds = [ReadwiseBaseUrl::class])
class ProductionReadwiseBaseUrl : ReadwiseBaseUrl {
    override fun get(): String = Readwise.BASE_URL
}

/** Readwise API v2. The token goes only in the Authorization header; nothing here logs. */
@Single(binds = [ReadwiseApi::class])
class ReadwiseHttpApi(
    @Provided private val httpClient: HttpClient,
    private val baseUrl: ReadwiseBaseUrl,
) : ReadwiseApi {

    override suspend fun checkToken(token: String): ReadwiseResult = call(expect = 204) {
        httpClient.get(baseUrl.get() + "/api/v2/auth/") {
            header(HttpHeaders.Authorization, "Token $token")
            timeout { requestTimeoutMillis = TIMEOUT_MS }
        }
    }

    override suspend fun send(token: String, highlights: List<ReadwiseHighlight>): ReadwiseResult = call(expect = 200) {
        httpClient.post(baseUrl.get() + "/api/v2/highlights/") {
            header(HttpHeaders.Authorization, "Token $token")
            setBody(TextContent(body(highlights).toString(), ContentType.Application.Json))
            timeout { requestTimeoutMillis = TIMEOUT_MS }
        }
    }

    private suspend fun call(expect: Int, request: suspend () -> HttpResponse): ReadwiseResult = try {
        val response = request()
        when (val status = response.status.value) {
            expect -> ReadwiseResult.Ok
            401, 403 -> ReadwiseResult.Unauthorized
            429 -> ReadwiseResult.RetryAfter(
                parseRetryAfterMillis(response.headers[HttpHeaders.RetryAfter], Clock.System.now().toEpochMilliseconds())?.div(1000)
                    ?: DEFAULT_RETRY_AFTER_S,
            )
            else -> if (status in 200..299 && expect == 204) ReadwiseResult.Ok else ReadwiseResult.Unavailable
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: HttpRequestTimeoutException) {
        ReadwiseResult.Unavailable
    } catch (e: Exception) {
        // No connection or no name lookup. shortcut: every other failure reads as offline too.
        ReadwiseResult.Offline
    }

    companion object {
        private const val TIMEOUT_MS = 30_000L
        private const val DEFAULT_RETRY_AFTER_S = 60L

        /** `{"highlights": [...]}`: category books, location_type order, source parrot; no source_url. */
        fun body(highlights: List<ReadwiseHighlight>): JsonObject = buildJsonObject {
            put(
                "highlights",
                JsonArray(
                    highlights.map { highlight ->
                        buildJsonObject {
                            put("text", highlight.text)
                            put("title", highlight.title)
                            highlight.author?.let { put("author", it) }
                            highlight.note?.let { put("note", it) }
                            put("location", highlight.location)
                            put("location_type", "order")
                            put("highlighted_at", highlight.highlightedAt.toString())
                            put("source_type", "parrot")
                            put("category", "books")
                        }
                    },
                ),
            )
        }
    }
}

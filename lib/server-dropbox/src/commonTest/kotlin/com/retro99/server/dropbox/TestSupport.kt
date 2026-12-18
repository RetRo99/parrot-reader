package com.retro99.server.dropbox

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf

const val TEST_KEY = "test-app-key"

/** Every request a test client made, in order, and the scripted answers. */
class FakeDropbox(private val answer: MockRequestHandleScope.(HttpRequestData, Int) -> HttpResponseData) {
    val requests = mutableListOf<HttpRequestData>()
    val bodies = mutableListOf<String>()

    val client = HttpClient(
        MockEngine { request ->
            requests += request
            bodies += request.body.toByteArray().decodeToString()
            answer(request, requests.size)
        },
    ) { expectSuccess = false }
}

fun MockRequestHandleScope.json(body: String, status: HttpStatusCode = HttpStatusCode.OK) =
    respond(body, status, headersOf(HttpHeaders.ContentType, "application/json"))

val HttpRequestData.route: String get() = url.encodedPath

const val TOKEN_JSON =
    """{"access_token":"AT-1","token_type":"bearer","expires_in":14400,"refresh_token":"RT-1","scope":"files.content.read files.metadata.read","account_id":"dbid:acct"}"""

package com.retro99.server.audiobookshelf

import com.github.michaelbull.result.getError
import com.retro99.base.result.AppError
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import com.retro99.server.api.ServerProbeOutcome
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.test.runTest
import kotlinx.io.IOException
import kotlin.coroutines.cancellation.CancellationException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs

class AudiobookshelfAuthenticatorErrorsTest {
    private fun failingWith(error: Throwable) = AudiobookshelfAuthenticator(
        HttpClient(MockEngine { throw error }) { install(ContentNegotiation) { json() } },
    )

    @Test
    fun plainIoFailureOnSignInIsANetworkError() = runTest {
        val result = failingWith(IOException("stream closed")).login("http://abs.test", "u", "p")
        assertIs<AppError.NetworkError>(result.getError())
    }

    @Test
    fun cancelledServerCheckStaysCancelled() = runTest {
        assertFailsWith<CancellationException> {
            failingWith(CancellationException("left the screen")).validateServer("http://abs.test")
        }
    }

    // A server that is off, on the web: the web engine (Platform.wasmJs.kt) rethrows Ktor's
    // "Fail to fetch" as an IOException carrying the browser notice's words.
    @Test
    fun browserFetchFailureOnServerCheckIsUnreachable() = runTest {
        assertEquals(ServerProbeOutcome.Unreachable, failingWith(IOException("Parrot could not reach this server from your browser.", Error("Fail to fetch"))).probe("http://abs.test"))
    }

    @Test
    fun reachableServerOfAnotherKindIsAMismatch() = runTest {
        assertEquals(ServerProbeOutcome.Mismatch, AudiobookshelfAuthenticator(HttpClient(MockEngine { respond("<html>not audiobookshelf</html>") })).probe("http://abs.test"))
    }

    // As Storyteller: a server answering /login with JSON Parrot cannot read gets the clear message.
    @Test
    fun unreadableSignInAnswerIsAnUnexpectedResponse() = runTest {
        val authenticator = AudiobookshelfAuthenticator(
            HttpClient(MockEngine { respond("""{"not":"abs"}""", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())) }) {
                install(ContentNegotiation) { json() }
            },
        )
        val error = authenticator.login("http://abs.test", "u", "p").getError()
        assertEquals(AppError.AuthError("Server returned an unexpected response"), error)
    }
}

package com.retro99.server.audiobookshelf

import com.retro99.base.server.ServerAddress
import com.retro99.network.implementation.installServerAccess
import com.retro99.server.api.PendingServerAccess
import com.retro99.server.api.RequestAccess
import com.retro99.server.api.ServerAccess
import com.retro99.server.api.ServerHeader
import com.retro99.server.api.ServerProbeOutcome
import com.retro99.server.api.ServerType
import com.retro99.server.api.withPendingServerAccess
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import kotlinx.coroutines.test.runTest
import kotlin.coroutines.coroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/** The address check (server type, /ping) of a server behind a proxy carries the headers typed in Advanced, as sign-in does. */
class AudiobookshelfAddressCheckHeadersTest {
    private val secret = ServerHeader("X-Parrot-Test", "open-sesame")
    private val base = "https://abs.example"
    private val seen = mutableListOf<Pair<String, String?>>()

    private object PendingAwareAccess : ServerAccess {
        override suspend fun forRequest(url: String): RequestAccess {
            val pending = coroutineContext[PendingServerAccess]?.config
            return if (pending != null && ServerAddress.sameOrigin(pending.baseUrl, url)) RequestAccess(url, pending.headers) else RequestAccess(url)
        }
        override fun localFailed(serverId: String) = Unit
    }

    private fun authenticator() = AudiobookshelfAuthenticator(
        HttpClient(MockEngine { request ->
            seen += request.url.encodedPath to request.headers[secret.name]
            respond("""{"success":true}""")
        }) { installServerAccess(PendingAwareAccess) },
    )

    @Test
    fun `the type check on the address sends the typed headers`() = runTest {
        val outcome = withPendingServerAccess(ServerType.Audiobookshelf, base, listOf(secret), null) { authenticator().probe(base) }
        assertIs<ServerProbeOutcome.Match>(outcome)
        assertEquals(listOf<Pair<String, String?>>("/ping" to "open-sesame"), seen)
    }

    @Test
    fun `the connection check sends the typed headers`() = runTest {
        withPendingServerAccess(ServerType.Audiobookshelf, base, listOf(secret), null) { authenticator().validateServer(base) }
        assertEquals(listOf<Pair<String, String?>>("/ping" to "open-sesame"), seen)
    }

    @Test
    fun `with no headers typed nothing extra is sent`() = runTest {
        authenticator().probe(base)
        assertEquals(listOf<Pair<String, String?>>("/ping" to null), seen)
    }
}

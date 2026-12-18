package com.retro99.parrot.initializer

import com.retro99.server.api.ServerTokenProvider
import com.retro99.network.implementation.HttpClientProvider
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockEngineConfig
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.get
import io.ktor.http.HttpHeaders
import kotlinx.serialization.json.Json
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertFalse

class CoverRequestAcceptTest {

    // The app client negotiates JSON (C3 review); a cover request through the image client must not ask for it.
    @Test
    fun coverRequestsDoNotAskForJson() = runBlocking {
        val accepts = mutableListOf<String>()
        // The app's own client setup (JSON negotiation included), on a mock engine.
        val appClient = HttpClientProvider(MockEngine, Json, com.retro99.server.api.NoServerAccess).provide {
            engine {
                (this as MockEngineConfig).addHandler { request ->
                    accepts += request.headers.getAll(HttpHeaders.Accept).orEmpty()
                    respond(ByteArray(0))
                }
            }
        }
        val initializer = CoilInitializer(
            appClient,
            CoverRegistry(emptyList()),
            object : ServerTokenProvider {
                override suspend fun refreshToken(serverId: String): String? = null
                override suspend fun getToken(serverId: String): String? = null
            },
            CatalogueImageSource(NoCatalogues, NoUsers, NoAccounts),
            NoCoverOverrides,
            com.retro99.server.api.NoServerAccess,
        )

        initializer.newImageClient().get("https://books.example/cover.jpg")

        assertFalse(accepts.any { "json" in it }, "Accept was $accepts")
    }
}

package com.retro99.server.opds

import com.retro99.base.server.ServerAddress
import com.retro99.preferences.testing.InMemoryPreferences
import com.retro99.server.api.CatalogueConnectionResult
import com.retro99.server.api.PendingServerAccess
import com.retro99.server.api.RequestAccess
import com.retro99.server.api.ServerAccess
import com.retro99.server.api.ServerHeader
import com.retro99.server.api.ServerType
import com.retro99.server.api.pendingServerAccess
import com.retro99.server.implementation.CatalogueAccessStoreImpl
import com.retro99.server.implementation.OpdsCredentialStoreImpl
import com.retro99.user.api.ProfileDatabaseDeleter
import com.retro99.user.implementation.ProfileWorkRegistryImpl
import com.retro99.user.implementation.UserRegistryImpl
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.HttpClientEngineFactory
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockEngineConfig
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

/** A catalogue behind an auth proxy can be checked before it is added: the check carries the headers typed in Advanced. */
class CatalogueAddressAccessTest {
    private val secret = ServerHeader("CF-Access-Client-Secret", "s3cret")
    private val address = "https://books.example/opds"
    private val seen = mutableListOf<Pair<String, String?>>()

    /** Gives a server being added its headers, like the app's access rules do for the request's own address. */
    private object PendingAwareAccess : ServerAccess {
        override suspend fun forRequest(url: String): RequestAccess {
            val pending = coroutineContext[PendingServerAccess]?.config
            return if (pending != null && ServerAddress.sameOrigin(pending.baseUrl, url)) RequestAccess(url, pending.headers) else RequestAccess(url)
        }
        override fun localFailed(serverId: String) = Unit
    }

    private fun factory(): OpdsCatalogueRepositoryFactory {
        val preferences = InMemoryPreferences()
        val profileWork = ProfileWorkRegistryImpl()
        val users = UserRegistryImpl(preferences, profileWork, lazyOf(ProfileDatabaseDeleter {}))
        val documents = MemoryDocuments { users.getActiveProfileId() }
        val engineFactory = object : HttpClientEngineFactory<MockEngineConfig> {
            override fun create(block: MockEngineConfig.() -> Unit): HttpClientEngine = MockEngine { request ->
                seen += request.url.toString() to request.headers[secret.name]
                respond(OpdsCatalogueRepositoryTest.FEED, headers = headersOf(HttpHeaders.ContentType, "application/opds+json"))
            }
        }
        return OpdsCatalogueRepositoryFactory(engineFactory, users, OpdsCredentialStoreImpl(preferences), CatalogueAccessStoreImpl(preferences), preferences, profileWork, documents.session, documents, PendingAwareAccess)
    }

    @Test fun the_check_of_a_new_address_carries_the_headers_typed_in_advanced() = runTest {
        val factory = factory()

        val result = withContext(pendingServerAccess(ServerType.Opds, address, listOf(secret), null)) { factory.validate(address, null) }

        assertIs<CatalogueConnectionResult.Accepted>(result)
        assertEquals(listOf<Pair<String, String?>>(address to secret.value), seen)
    }

    @Test fun without_advanced_settings_the_check_sends_nothing_extra() = runTest {
        val result = factory().validate(address, null)

        assertIs<CatalogueConnectionResult.Accepted>(result)
        assertNull(seen.single().second)
    }
}

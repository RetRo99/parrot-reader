package com.retro99.server.opds

import com.retro99.user.api.ProfileDatabaseDeleter
import com.retro99.preferences.testing.InMemoryPreferences
import com.retro99.server.api.CatalogueConnectionResult
import com.retro99.server.api.OpdsAccountDetails
import com.retro99.server.implementation.CatalogueAccessStoreImpl
import com.retro99.server.implementation.OpdsCredentialStoreImpl
import com.retro99.user.implementation.ProfileWorkRegistryImpl
import com.retro99.user.implementation.UserRegistryImpl
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.HttpClientEngineFactory
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockEngineConfig
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** QA-BUG-0184: a catalogue that answers 401 with a Basic challenge is one that needs an account, not one that cannot be reached. */
class CatalogueSignInNeededValidationTest {
    private fun factory(): OpdsCatalogueRepositoryFactory {
        val preferences = InMemoryPreferences()
        val profileWork = ProfileWorkRegistryImpl()
        val users = UserRegistryImpl(preferences, profileWork, lazyOf(ProfileDatabaseDeleter {}))
        val documents = MemoryDocuments { users.getActiveProfileId() }
        val engineFactory = object : HttpClientEngineFactory<MockEngineConfig> {
            override fun create(block: MockEngineConfig.() -> Unit): HttpClientEngine = MockEngine {
                // Standard Ebooks' answer, header for header.
                respond(
                    "<html/>",
                    HttpStatusCode.Unauthorized,
                    headersOf(
                        HttpHeaders.WWWAuthenticate to listOf("Basic realm=\"Enter your Patrons Circle email address and leave the password empty.\""),
                        HttpHeaders.ContentType to listOf("application/xhtml+xml; charset=utf-8"),
                    ),
                )
            }
        }
        return OpdsCatalogueRepositoryFactory(engineFactory, users, OpdsCredentialStoreImpl(preferences), CatalogueAccessStoreImpl(preferences), preferences, profileWork, documents.session, documents, com.retro99.server.api.NoServerAccess)
    }

    @Test fun a_basic_challenge_without_an_account_says_the_catalogue_needs_one() = runTest {
        assertEquals(CatalogueConnectionResult.NeedsBasic, factory().validate("https://standardebooks.org/feeds/opds", null))
    }

    @Test fun a_basic_challenge_with_an_account_says_the_sign_in_was_refused() = runTest {
        assertEquals(CatalogueConnectionResult.InvalidCredentials, factory().validate("https://standardebooks.org/feeds/opds", OpdsAccountDetails("a@b.example", "")))
    }
}

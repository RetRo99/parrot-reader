package com.retro99.server.implementation

import com.retro99.preferences.testing.InMemoryPreferences
import com.retro99.server.api.*
import kotlinx.coroutines.test.runTest
import kotlin.test.*

class CatalogueLogoutTest {
    @Test fun logout_all_clears_catalogue_accounts_and_their_work_but_keeps_sources() = runTest {
        val preferences = InMemoryPreferences()
        val credentials = OpdsCredentialStoreImpl(preferences)
        val cancelled = mutableListOf<String>()
        val controller = object : CatalogueWorkController {
            override suspend fun cancel(profileId: String, sourceId: String) { cancelled += "$profileId:$sourceId" }
        }
        val registry = ServerRegistryImpl(preferences, RegistryUser("a"), emptyList(), credentials, CatalogueAccessStoreImpl(preferences), listOf(controller))
        val public = registry.addServerWithId("public", "Public", ServerType.Opds, "https://books.example/public/")
        val private = registry.addServerWithId("private", "Private", ServerType.Opds, "https://books.example/private/")
        credentials.save("a", private.id, OpdsAccountDetails("patron", ""))
        credentials.save("b", private.id, OpdsAccountDetails("other", "password"))
        registry.clearAllCredentials()
        assertNull(credentials.get("a", private.id))
        assertNotNull(credentials.get("b", private.id))
        // A catalogue that never had account details has nothing private to lose.
        // Twice: before the account details go and after, outside the registry's lock (QA-BUG-0617).
        assertEquals(listOf("a:private", "a:private"), cancelled)
        assertEquals(setOf(public, private), registry.getAllServers().toSet())
        assertTrue(registry.getAuthenticatedServers().isEmpty())
    }
}

class DropboxCredentialsStayAuthenticatedTest {
    @Test fun a_saved_dropbox_server_is_authenticated_and_has_no_expiry_to_run_out() = runTest {
        val preferences = InMemoryPreferences()
        val registry = ServerRegistryImpl(
            preferences, RegistryUser("a"), emptyList(), OpdsCredentialStoreImpl(preferences),
            CatalogueAccessStoreImpl(preferences), emptyList(),
        )
        val server = registry.addServer("Dropbox", ServerType.Dropbox, "https://content.dropboxapi.com", listOf("dbid:one"))
        registry.saveCredentials(ServerCredentials(server.id, "Dropbox", accessToken = "", refreshToken = "RT", expiresAt = null))
        assertEquals(listOf(server), registry.getAuthenticatedServers())
        assertEquals("RT", registry.getCredentials(server.id)?.refreshToken)
        assertEquals(null, registry.getCredentials(server.id)?.expiresAt)
        // the same Dropbox account is not added twice
        assertFailsWith<DuplicateServerException> {
            registry.addServer("Dropbox", ServerType.Dropbox, "https://content.dropboxapi.com/again", listOf("dbid:one"))
        }
    }
}

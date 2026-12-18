package com.retro99.server.implementation

import com.retro99.preferences.api.PreferencesKey
import com.retro99.preferences.testing.InMemoryPreferences
import com.retro99.server.api.*
import kotlinx.coroutines.test.runTest
import kotlin.test.*

/** A WebDAV server is a catalogue source: its list, account and clean-up are the catalogue ones, and nothing of it is a library login. */
class WebdavSourceTest {
    private val preferences = InMemoryPreferences()
    private val credentials = OpdsCredentialStoreImpl(preferences)
    private val cancelled = mutableListOf<String>()
    private val controller = object : CatalogueWorkController { override suspend fun cancel(profileId: String, sourceId: String) { cancelled += sourceId } }
    private val registry = ServerRegistryImpl(preferences, RegistryUser("a"), emptyList(), credentials, CatalogueAccessStoreImpl(preferences), listOf(controller))

    @Test fun a_webdav_server_is_kept_in_the_catalogue_source_list_with_its_address_kept_exactly() = runTest {
        val server = registry.addServerWithId("dav", "My cloud", ServerType.Webdav, "https://cloud.example/remote.php/dav/files/rok/")

        assertEquals("https://cloud.example/remote.php/dav/files/rok/", server.baseUrl, "no trailing slash is trimmed")
        val catalogue = preferences.getStringOrNull(PreferencesKey.UserScoped("a", PreferencesKey.CatalogueSources.name))
        val library = preferences.getStringOrNull(PreferencesKey.UserScoped("a", PreferencesKey.RegisteredServers.name))
        assertTrue(catalogue.orEmpty().contains("\"webdav\""), catalogue)
        assertFalse(library.orEmpty().contains("webdav"), "not in the library server list")
        assertEquals(server, registryWithOwnStores(preferences, RegistryUser("a")).getServer("dav"))
    }

    @Test fun the_account_goes_to_the_catalogue_store_and_never_the_library_credentials() = runTest {
        val server = registry.addServerWithId("dav", "My cloud", ServerType.Webdav, "https://cloud.example/dav/")
        registry.saveAccount(server.id, OpdsAccountDetails("rok", "app-password"))

        assertEquals(OpdsAccountDetails("rok", "app-password"), credentials.get("a", server.id))
        assertFailsWith<IllegalStateException> { registry.saveCredentials(ServerCredentials(server.id, "rok", "token")) }
        assertNull(registry.getCredentials(server.id))
        assertFalse(preferences.getStringOrNull(PreferencesKey.UserScoped("a", PreferencesKey.ServerCredentials.name)).orEmpty().contains("app-password"))
    }

    @Test fun removing_the_server_removes_its_account_and_cancels_its_work() = runTest {
        val server = registry.addServerWithId("dav", "My cloud", ServerType.Webdav, "https://cloud.example/dav/")
        credentials.save("a", server.id, OpdsAccountDetails("rok", "pw"))

        registry.removeServer(server.id)

        assertNull(registry.getServer(server.id))
        assertNull(credentials.get("a", server.id))
        assertEquals(listOf(server.id), cancelled.distinct(), "work is stopped before and after the removal (develop)")
    }

    @Test fun moving_the_server_to_another_host_drops_the_account() = runTest {
        val server = registry.addServerWithId("dav", "My cloud", ServerType.Webdav, "https://cloud.example/dav/")
        credentials.save("a", server.id, OpdsAccountDetails("rok", "pw"))

        registry.updateServer(server.copy(baseUrl = "https://elsewhere.example/dav/"))

        assertNull(credentials.get("a", server.id), "a password never follows the server to another host")
    }

    @Test fun a_webdav_server_has_the_catalogue_capabilities() {
        val capabilities = ServerType.Webdav.getCapabilities()
        assertTrue(capabilities.supportsCatalogueBrowsing)
        assertFalse(capabilities.contributesToLibrary)
        assertFalse(capabilities.supportsReaderRepository)
    }
}

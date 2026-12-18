package com.retro99.server.implementation

import com.retro99.preferences.testing.InMemoryPreferences
import com.retro99.server.api.*
import kotlinx.coroutines.test.runTest
import kotlin.test.*

class DropboxAccountsTest {
    private fun registry(): ServerRegistryImpl {
        val preferences = InMemoryPreferences()
        return ServerRegistryImpl(
            preferences, RegistryUser("a"), emptyList(), OpdsCredentialStoreImpl(preferences),
            CatalogueAccessStoreImpl(preferences), emptyList(),
        )
    }

    private val api = "https://content.dropboxapi.com"

    @Test fun a_second_dropbox_account_is_a_second_server_although_the_address_is_the_same() = runTest {
        val registry = registry()
        val first = registry.addServer("Dropbox", ServerType.Dropbox, api, listOf("dbid:one"))
        val second = registry.addServer("Dropbox 2", ServerType.Dropbox, api, listOf("dbid:two"))
        assertNotEquals(first.id, second.id)
        assertEquals(setOf(first.id, second.id), registry.getAllServers().map { it.id }.toSet())
    }

    @Test fun the_same_dropbox_account_is_refused_whatever_the_address() = runTest {
        val registry = registry()
        val first = registry.addServer("Dropbox", ServerType.Dropbox, api, listOf("dbid:one"))
        val refused = assertFailsWith<DuplicateServerException> {
            registry.addServer("Dropbox", ServerType.Dropbox, api, listOf("dbid:one"))
        }
        assertEquals(first.id, refused.existingServerId)
    }

    @Test fun other_server_types_are_still_one_per_address() = runTest {
        val registry = registry()
        registry.addServer("A", ServerType.Storyteller, "https://s.example", listOf("one"))
        assertFailsWith<DuplicateServerException> {
            registry.addServer("B", ServerType.Storyteller, "https://s.example", listOf("two"))
        }
    }
}

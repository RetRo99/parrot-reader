package com.retro99.server.implementation

import com.retro99.preferences.api.*
import com.retro99.preferences.testing.InMemoryPreferences
import com.retro99.server.api.*
import com.retro99.user.api.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlin.test.*

class ServerRegistryPersistenceTest {
    @Test fun catalogue_address_is_exact_through_add_update_and_restart() = runTest {
        val addresses = listOf("https://catalogue.example/opds/", "https://catalogue.example/opds", "https://catalogue.example/opds/?key=secret&library=2", "https://catalogue.example/a/deep/library/feed/")
        val preferences = InMemoryPreferences()
        val registry = registry(preferences)
        for ((index, address) in addresses.withIndex()) {
            val added = registry.addServerWithId("source-$index", "Catalogue", ServerType.Opds, address)
            assertEquals(address, added.baseUrl)
            assertEquals(address, registry(preferences).getServer(added.id)?.baseUrl)
            val updatedAddress = addresses[(index + 1) % addresses.size]
            registry.updateServer(added.copy(baseUrl = updatedAddress))
            assertEquals(updatedAddress, registry.getServer(added.id)?.baseUrl)
            assertEquals(updatedAddress, registry(preferences).getServer(added.id)?.baseUrl)
        }
    }

    @Test fun existing_types_still_trim_trailing_slashes_on_add() = runTest {
        val registry = registry(InMemoryPreferences())
        for (type in listOf(ServerType.Storyteller, ServerType.Audiobookshelf, ServerType.Local, ServerType.ParrotCloud)) {
            assertEquals("https://library.example", registry.addServerWithId(type.identifier, type.displayName, type, "https://library.example///").baseUrl)
        }
    }
    @Test fun second_add_of_the_same_server_is_refused_and_nothing_is_saved() = runTest {
        for (type in listOf(ServerType.Storyteller, ServerType.Audiobookshelf)) {
            for (again in listOf("https://library.example", "https://library.example/", "HTTPS://Library.Example", "https://library.example:443//")) {
                val preferences = InMemoryPreferences()
                val registry = registry(preferences)
                val first = registry.addServer("First", type, "https://library.example/")
                val stored = preferences.getStringOrNull(PreferencesKey.UserScoped("profile-a", "RegisteredServers"))
                val refused = assertFailsWith<DuplicateServerException>("$type $again") { registry.addServer("Again", type, again) }
                assertEquals(first.id, refused.existingServerId)
                assertEquals(listOf(first), registry.getAllServers())
                assertEquals(stored, preferences.getStringOrNull(PreferencesKey.UserScoped("profile-a", "RegisteredServers")))
                assertEquals(listOf(first), registry(preferences).getAllServers())
            }
        }
    }

    @Test fun changing_an_address_to_another_entrys_is_refused_and_nothing_is_saved() = runTest {
        val preferences = InMemoryPreferences()
        val registry = registry(preferences)
        val home = registry.addServer("Home", ServerType.Audiobookshelf, "http://10.0.2.2:13378")
        val other = registry.addServer("Other", ServerType.Audiobookshelf, "http://10.0.2.2:8807")
        val storyteller = registry.addServer("ST", ServerType.Storyteller, "http://10.0.2.2:8001")
        val stored = preferences.getStringOrNull(PreferencesKey.UserScoped("profile-a", "RegisteredServers"))
        val refused = assertFailsWith<DuplicateServerException> {
            registry.updateServer(other.copy(baseUrl = "HTTP://10.0.2.2:13378/"))
        }
        assertEquals(home.id, refused.existingServerId)
        assertEquals(other, registry.getServer(other.id))
        assertEquals(stored, preferences.getStringOrNull(PreferencesKey.UserScoped("profile-a", "RegisteredServers")))
        // Another type at that address, a new free address, a rename and the same address are fine.
        registry.updateServer(storyteller.copy(baseUrl = "http://10.0.2.2:13378"))
        registry.updateServer(other.copy(baseUrl = "http://10.0.2.2:8808"))
        registry.updateServer(home.copy(name = "Renamed", baseUrl = "http://10.0.2.2:13378/"))
        assertEquals("http://10.0.2.2:8808", registry(preferences).getServer(other.id)?.baseUrl)
        assertEquals("Renamed", registry(preferences).getServer(home.id)?.name)
    }

    @Test fun entries_already_twins_can_still_be_renamed_and_given_instance_ids() = runTest {
        val preferences = InMemoryPreferences()
        val twins = listOf("one", "two").map { ServerConfig(it, it, ServerType.Audiobookshelf, "http://10.0.2.2:8807", 0L) }
        preferences.putObject(PreferencesKey.UserScoped("profile-a", "RegisteredServers"), twins)
        val registry = registry(preferences)
        registry.updateServer(twins[0].copy(name = "Renamed", instanceIds = listOf(ID_A)))
        registry.updateServer(twins[1].copy(instanceIds = listOf(ID_A)))
        assertEquals(listOf(ID_A), registry(preferences).getServer("two")?.instanceIds)
        assertEquals("Renamed", registry(preferences).getServer("one")?.name)
    }

    @Test fun different_servers_are_still_added() = runTest {
        val registry = registry(InMemoryPreferences())
        registry.addServer("A", ServerType.Audiobookshelf, "http://10.0.2.2:8807", listOf(ID_A))
        // Another type at the same address, another port, another path, another host, another scheme.
        registry.addServer("B", ServerType.Storyteller, "http://10.0.2.2:8807")
        registry.addServer("C", ServerType.Audiobookshelf, "http://10.0.2.2:8808", listOf(ID_B))
        registry.addServer("D", ServerType.Audiobookshelf, "http://10.0.2.2:8807/abs")
        registry.addServer("E", ServerType.Audiobookshelf, "http://library.example:8807")
        registry.addServer("F", ServerType.Audiobookshelf, "https://10.0.2.2:8807")
        assertEquals(6, registry.getAllServers().size)
    }

    @Test fun audiobookshelf_under_another_address_with_a_shared_instance_id_is_refused() = runTest {
        val preferences = InMemoryPreferences()
        val registry = registry(preferences)
        val first = registry.addServer("ABS", ServerType.Audiobookshelf, "http://10.0.2.2:8807", listOf(ID_A, ID_B))
        assertEquals(listOf(ID_A, ID_B), registry(preferences).getServer(first.id)?.instanceIds)
        val refused = assertFailsWith<DuplicateServerException> {
            registry.addServer("ABS", ServerType.Audiobookshelf, "http://localhost:8808", listOf(ID_C, ID_B))
        }
        assertEquals(first.id, refused.existingServerId)
        assertEquals(listOf(first), registry(preferences).getAllServers())
        // No ids from the sign-in: nothing to compare, the different address is added.
        registry.addServer("ABS", ServerType.Audiobookshelf, "http://localhost:8808")
        assertEquals(2, registry.getAllServers().size)
    }

    @Test fun parrot_cloud_and_fixed_id_entries_can_be_added_again() = runTest {
        val preferences = InMemoryPreferences()
        val registry = registry(preferences)
        registry.addServerWithId("parrot-cloud", "Parrot Cloud", ServerType.ParrotCloud, "https://cloud.example")
        registry.addServerWithId("parrot-cloud", "Parrot Cloud", ServerType.ParrotCloud, "https://cloud.example/")
        registry.addServerWithId("local", "Local", ServerType.Local, "local")
        registry.addServerWithId("local", "Local", ServerType.Local, "local")
        // Restoring an existing library entry under its own id is not a new entry.
        val abs = registry.addServer("ABS", ServerType.Audiobookshelf, "http://10.0.2.2:8807", listOf(ID_A))
        registry.addServerWithId(abs.id, "ABS", ServerType.Audiobookshelf, "http://10.0.2.2:8807/")
        assertEquals(setOf("parrot-cloud", "local", abs.id), registry(preferences).getAllServers().map { it.id }.toSet())
    }

    @Test fun existing_duplicates_in_storage_are_kept() = runTest {
        val preferences = InMemoryPreferences()
        val twins = listOf("one", "two").map { ServerConfig(it, it, ServerType.Audiobookshelf, "http://10.0.2.2:8807", 0L) }
        preferences.putObject(PreferencesKey.UserScoped("profile-a", "RegisteredServers"), twins)
        val registry = registry(preferences)
        assertEquals(twins.toSet(), registry.getAllServers().toSet())
        assertFailsWith<DuplicateServerException> { registry.addServer("three", ServerType.Audiobookshelf, "http://10.0.2.2:8807") }
        assertEquals(twins.toSet(), registry(preferences).getAllServers().toSet())
    }

    private fun registry(preferences: InMemoryPreferences, profile: String = "profile-a") =
        registryWithOwnStores(preferences, RegistryUser(profile))

    @Test fun a_server_of_an_unknown_type_is_skipped_and_kept_and_the_others_still_load() = runTest {
        val preferences = InMemoryPreferences()
        val key = PreferencesKey.UserScoped("profile-a", "RegisteredServers")
        val future = """{"id":"f1","name":"Future","type":"futuretype","baseUrl":"https://f.example","addedAt":5}"""
        val known = """{"id":"a1","name":"Home","type":"${ServerType.Audiobookshelf.identifier}","baseUrl":"https://h.example","addedAt":1}"""
        preferences.putString(key, "[$known,$future]")
        val registry = registry(preferences)
        assertEquals(listOf("a1"), registry.getAllServers().map { it.id })
        registry.addServer("Other", ServerType.Storyteller, "https://s.example")
        val stored = preferences.getStringOrNull(key)!!
        assertTrue(stored.contains("futuretype") && stored.contains("\"f1\""), stored)
        assertEquals(2, registry(preferences).getAllServers().size)
        registry.removeServer("a1")
        assertTrue(preferences.getStringOrNull(key)!!.contains("futuretype"))
    }

    // QA-BUG-0332: a newer build's entry of a known type with a field this build cannot read must survive a downgrade's save.
    @Test fun a_known_type_entry_that_fails_to_decode_is_hidden_and_written_back_untouched() = runTest {
        val preferences = InMemoryPreferences()
        val key = PreferencesKey.UserScoped("profile-a", "RegisteredServers")
        val newer = """{"id":"b1","name":"Newer","type":"${ServerType.Audiobookshelf.identifier}","baseUrl":"https://b.example","addedAt":"not a number","newRequired":{"x":1}}"""
        val known = """{"id":"a1","name":"Home","type":"${ServerType.Audiobookshelf.identifier}","baseUrl":"https://h.example","addedAt":1}"""
        preferences.putString(key, "[$known,$newer]")
        val registry = registry(preferences)
        assertEquals(listOf("a1"), registry.getAllServers().map { it.id })
        registry.addServer("Other", ServerType.Storyteller, "https://s.example")
        val stored = Json.parseToJsonElement(preferences.getStringOrNull(key)!!).jsonArray
        assertTrue(Json.parseToJsonElement(newer) in stored, stored.toString())
        assertEquals(listOf("a1"), registry(preferences).getAllServers().map { it.id }.filter { it == "a1" || it == "b1" })
    }

    @Test fun a_catalogue_source_of_an_unknown_type_is_skipped_and_kept() = runTest {
        val preferences = InMemoryPreferences()
        val key = PreferencesKey.UserScoped("profile-a", "CatalogueSources")
        val future = """{"id":"f1","name":"Future","type":"futuretype","baseUrl":"https://f.example","addedAt":5}"""
        val known = """{"id":"c1","name":"Books","type":"opds","baseUrl":"https://c.example/opds/","addedAt":1}"""
        preferences.putString(key, "[$known,$future]")
        val registry = registry(preferences)
        assertEquals(listOf("c1"), registry.getAllServers().map { it.id })
        registry.addServerWithId("c2", "More", ServerType.fromIdentifier("opds")!!, "https://d.example/opds/")
        assertTrue(preferences.getStringOrNull(key)!!.contains("futuretype"))
        assertEquals(2, registry(preferences).getAllServers().size)
    }

    @Test fun adding_catalogue_keeps_registered_servers_readable_by_old_decoder() = runTest {
        val preferences = InMemoryPreferences()
        val registry = registry(preferences)
        val existing = listOf(ServerType.Storyteller, ServerType.Audiobookshelf, ServerType.ParrotCloud, ServerType.Local)
        existing.forEach { registry.addServerWithId(it.identifier, it.displayName, it, "https://library.example/") }
        val before = preferences.getStringOrNull(PreferencesKey.UserScoped("profile-a", "RegisteredServers"))
        registry.addServerWithId("catalogue", "Catalogue", ServerType.fromIdentifier("opds")!!, "https://catalogue.example/opds/")
        val stored = preferences.getStringOrNull(PreferencesKey.UserScoped("profile-a", "RegisteredServers"))!!
        assertEquals(before, stored)
        val decoded = Json { ignoreUnknownKeys = true }.decodeFromString<List<LegacyConfig>>(stored)
        assertEquals(existing.map { it.identifier }.toSet(), decoded.map { it.id }.toSet())
        assertEquals(5, registry(preferences).getAllServers().size)
        assertTrue(registry(preferences, "profile-b").getAllServers().isEmpty())
    }

    @Test fun catalogue_add_update_remove_roll_back_on_failed_write() = runTest {
        val preferences = InMemoryPreferences()
        val registry = registry(preferences)
        val opds = ServerType.fromIdentifier("opds")!!
        preferences.failWrites = true
        assertFailsWith<IllegalStateException> { registry.addServerWithId("catalogue", "Catalogue", opds, "https://catalogue.example/opds") }
        assertTrue(registry.getAllServers().isEmpty())
        preferences.failWrites = false
        val source = registry.addServerWithId("catalogue", "Catalogue", opds, "https://catalogue.example/opds")
        preferences.failWrites = true
        assertFailsWith<IllegalStateException> { registry.updateServer(source.copy(name = "Changed")) }
        assertEquals(source, registry.getServer(source.id))
        assertFailsWith<IllegalStateException> { registry.removeServer(source.id) }
        assertEquals(source, registry.getServer(source.id))
        assertEquals(source, registry(preferences).getServer(source.id))
        preferences.failWrites = false
        registry.updateServer(source.copy(name = "Changed"))
        assertEquals("Changed", registry(preferences).getServer(source.id)?.name)
        registry.removeServer(source.id)
        assertTrue(registry(preferences).getAllServers().isEmpty())
    }

    @Test fun library_server_logout_remove_and_rename_roll_back_on_failed_write() = runTest {
        // QA-BUG-0043: a failed save leaves memory as it is on disk.
        val preferences = InMemoryPreferences()
        val registry = registry(preferences)
        val server = registry.addServer("Storyteller", ServerType.Storyteller, "https://s.example")
        val credentials = ServerCredentials(server.id, "reader", "token")
        registry.saveCredentials(credentials)
        preferences.failWrites = true
        assertFailsWith<IllegalStateException> { registry.clearCredentials(server.id) }
        assertFailsWith<IllegalStateException> { registry.clearAllCredentials() }
        assertFailsWith<IllegalStateException> { registry.updateServer(server.copy(name = "Renamed")) }
        assertFailsWith<IllegalStateException> { registry.removeServer(server.id) }
        for (view in listOf(registry, registry(preferences))) {
            assertEquals(server, view.getServer(server.id))
            assertEquals(credentials, view.getCredentials(server.id))
        }
    }

    @Test fun removal_whose_server_list_fails_to_save_leaves_a_signed_out_server() = runTest {
        val preferences = InMemoryPreferences()
        val registry = registry(preferences)
        val server = registry.addServer("Storyteller", ServerType.Storyteller, "https://s.example")
        registry.saveCredentials(ServerCredentials(server.id, "reader", "token"))
        preferences.failWritesTo = "RegisteredServers"
        assertFailsWith<IllegalStateException> { registry.removeServer(server.id) }
        for (view in listOf(registry, registry(preferences))) {
            assertEquals(server, view.getServer(server.id))
            assertNull(view.getCredentials(server.id))
        }
        preferences.failWritesTo = null
        registry.removeServer(server.id)
        assertTrue(registry(preferences).getAllServers().isEmpty())
    }

    @Test fun removing_a_server_forgets_its_books_read_aloud_places() = runTest {
        val preferences = InMemoryPreferences()
        val registry = registry(preferences)
        val gone = registry.addServer("Storyteller", ServerType.Storyteller, "https://s.example")
        val kept = registry.addServer("Other", ServerType.Storyteller, "https://t.example")
        fun scoped(key: PreferencesKey) = PreferencesKey.UserScoped("profile-a", key.name)
        for (server in listOf(gone, kept)) {
            preferences.putObject(scoped(PreferencesKey.ReadAloudSentencePlaceBooks(server.id)), listOf("b1", "b2"))
            listOf("b1", "b2").forEach { book -> preferences.putString(scoped(PreferencesKey.ReadAloudSentencePlace(server.id, book)), "{}") }
        }

        registry.removeServer(gone.id)

        listOf("b1", "b2").forEach { book ->
            assertNull(preferences.getStringOrNull(scoped(PreferencesKey.ReadAloudSentencePlace(gone.id, book))), "place of $book")
            assertNotNull(preferences.getStringOrNull(scoped(PreferencesKey.ReadAloudSentencePlace(kept.id, book))), "other server's $book")
        }
        assertNull(preferences.getStringOrNull(scoped(PreferencesKey.ReadAloudSentencePlaceBooks(gone.id))))
    }

    private companion object {
        const val ID_A = "5d2a1f0e-7c3b-4e8a-9f61-0b2c3d4e5f60"
        const val ID_B = "a1b2c3d4-e5f6-4a7b-8c9d-0e1f2a3b4c5d"
        const val ID_C = "0f1e2d3c-4b5a-4968-8776-655443322110"
    }

    @Serializable private enum class LegacyType {
        @kotlinx.serialization.SerialName("storyteller") Storyteller,
        @kotlinx.serialization.SerialName("audiobookshelf") Audiobookshelf,
        @kotlinx.serialization.SerialName("parrot-cloud") ParrotCloud,
        @kotlinx.serialization.SerialName("local") Local,
    }
    @Serializable private data class LegacyConfig(val id: String, val name: String, val type: LegacyType, val baseUrl: String, val addedAt: Long, val lastConnectedAt: Long? = null)
}

internal class RegistryUser(private val profile: String) : UserRegistry {
    private val user = UserProfile(id = profile, name = profile, createdAt = 0L)
    override fun observeAllProfiles() = flowOf(listOf(user))
    override suspend fun getAllProfiles() = listOf(user)
    override suspend fun createProfile(id: String?, name: String, avatarId: Int?): UserProfile = error("unused")
    override suspend fun updateProfile(profile: UserProfile) = error("unused")
    override suspend fun deleteProfile(profileId: String) = error("unused")
    override suspend fun getProfile(profileId: String) = user.takeIf { it.id == profileId }
    override fun observeActiveProfile(): Flow<UserProfile?> = flowOf(user)
    override suspend fun getActiveProfile() = user
    override fun getActiveProfileId() = profile
    override suspend fun setActiveProfile(profileId: String) = error("unused")
    override suspend fun clearActiveProfile() = error("unused")
    override suspend fun hasProfiles() = true
    override fun isProfileActive() = true
}

/** A registry for tests that do not look at catalogue account details, status or work. */
internal fun registryWithOwnStores(preferences: Preferences, users: UserRegistry) = ServerRegistryImpl(
    preferences,
    users,
    emptyList(),
    OpdsCredentialStoreImpl(preferences),
    CatalogueAccessStoreImpl(preferences),
    emptyList(),
)

class ServerAccessPersistenceTest {
    private fun registry(preferences: InMemoryPreferences, profile: String = "profile-a") =
        registryWithOwnStores(preferences, RegistryUser(profile))

    @Test fun headers_and_local_address_survive_a_restart_for_a_library_server_and_a_catalogue() = runTest {
        val preferences = InMemoryPreferences()
        val registry = registry(preferences)
        val abs = registry.addServer("Home", ServerType.Audiobookshelf, "https://abs.example")
        val catalogue = registry.addServerWithId("cat", "Catalogue", ServerType.Opds, "https://opds.example/feed")
        val headers = listOf(ServerHeader("CF-Access-Client-Id", "id1"), ServerHeader("CF-Access-Client-Secret", "sec1"))
        registry.updateServer(abs.copy(headers = headers, localAddress = "http://192.168.1.10:13378"))
        registry.updateServer(catalogue.copy(headers = headers.take(1), localAddress = "http://192.168.1.10:8083/opds"))
        val reloaded = registry(preferences)
        assertEquals(headers, reloaded.getServer(abs.id)?.headers)
        assertEquals("http://192.168.1.10:13378", reloaded.getServer(abs.id)?.localAddress)
        assertEquals(headers.take(1), reloaded.getServer("cat")?.headers)
        assertEquals("http://192.168.1.10:8083/opds", reloaded.getServer("cat")?.localAddress)
    }

    @Test fun an_old_saved_server_without_the_fields_reads_with_none_and_keeps_the_entries_of_other_builds() = runTest {
        val preferences = InMemoryPreferences()
        val key = PreferencesKey.UserScoped("profile-a", "RegisteredServers")
        val old = """{"id":"a1","name":"Home","type":"${ServerType.Audiobookshelf.identifier}","baseUrl":"https://h.example","addedAt":1}"""
        val future = """{"id":"f1","name":"Future","type":"futuretype","baseUrl":"https://f.example","addedAt":5}"""
        preferences.putString(key, "[$old,$future]")
        val registry = registry(preferences)
        val server = registry.getServer("a1")!!
        assertTrue(server.headers.isEmpty())
        assertNull(server.localAddress)
        registry.updateServer(server.copy(headers = listOf(ServerHeader("X-A", "1")), localAddress = "http://10.0.0.5:13378"))
        val stored = preferences.getStringOrNull(key)!!
        assertTrue("futuretype" in stored, stored)
        assertEquals(listOf(ServerHeader("X-A", "1")), registry(preferences).getServer("a1")?.headers)
    }

    @Test fun a_rename_keeps_the_headers_but_a_new_host_drops_them() = runTest {
        val registry = registry(InMemoryPreferences())
        val abs = registry.addServer("Home", ServerType.Audiobookshelf, "https://abs.example")
        val withHeader = abs.copy(headers = listOf(ServerHeader("X-A", "1")), localAddress = "http://192.168.1.10:13378")
        registry.updateServer(withHeader)
        registry.updateServer(withHeader.copy(name = "Renamed", baseUrl = "https://abs.example/"))
        assertEquals(1, registry.getServer(abs.id)?.headers?.size)
        registry.updateServer(withHeader.copy(baseUrl = "https://other.example"))
        assertTrue(registry.getServer(abs.id)?.headers?.isEmpty() == true)
        assertEquals("http://192.168.1.10:13378", registry.getServer(abs.id)?.localAddress)
    }

    @Test fun a_catalogue_moved_to_another_host_drops_its_headers() = runTest {
        val registry = registry(InMemoryPreferences())
        val cat = registry.addServerWithId("cat", "Catalogue", ServerType.Opds, "https://opds.example/feed")
        registry.updateServer(cat.copy(headers = listOf(ServerHeader("X-A", "1"))))
        registry.updateServer(registry.getServer("cat")!!.copy(baseUrl = "https://opds.example/other-feed"))
        assertEquals(1, registry.getServer("cat")?.headers?.size)
        registry.updateServer(registry.getServer("cat")!!.copy(baseUrl = "https://elsewhere.example/feed"))
        assertTrue(registry.getServer("cat")?.headers?.isEmpty() == true)
    }

    @Test fun a_server_added_with_advanced_settings_keeps_them_and_one_for_another_address_does_not() = runTest {
        val preferences = InMemoryPreferences()
        val registry = registry(preferences)
        val headers = listOf(ServerHeader("CF-Access-Client-Id", "id1"))
        val pending = kotlinx.coroutines.withContext(pendingServerAccess(ServerType.Audiobookshelf, "https://abs.example", headers, "http://192.168.1.10:13378")) {
            registry.addServerWithPendingAccess("ABS", ServerType.Audiobookshelf, "https://abs.example")
        }
        assertEquals(headers, pending.headers)
        assertEquals(headers, registry(preferences).getServer(pending.id)?.headers)
        assertEquals("http://192.168.1.10:13378", registry(preferences).getServer(pending.id)?.localAddress)
        // Typed for one address, added at another: nothing is carried over.
        val other = kotlinx.coroutines.withContext(pendingServerAccess(ServerType.Audiobookshelf, "https://abs.example", headers, null)) {
            registry.addServerWithPendingAccess("Other", ServerType.Audiobookshelf, "https://other.example")
        }
        assertTrue(other.headers.isEmpty())
        // No pending settings: a plain add.
        assertTrue(registry.addServerWithPendingAccess("Plain", ServerType.Storyteller, "https://st.example").headers.isEmpty())
    }
}

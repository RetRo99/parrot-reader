package com.retro99.server.implementation

import com.retro99.preferences.testing.InMemoryPreferences
import com.retro99.server.api.*
import kotlinx.coroutines.test.runTest
import kotlin.test.*

class CatalogueLifecycleTest {
    @Test fun turn_off_keeps_account_and_source_and_cancels_work() = runTest {
        val fixture = Fixture()
        val source = fixture.add()
        fixture.registry.deactivateServer(source.id)
        assertEquals(source.copy(enabled = false), fixture.registry.getServer(source.id))
        assertNotNull(fixture.credentials.get("a", source.id))
        // Twice: before the change and after it, for work begun in between (the registry's lock is not held meanwhile, QA-BUG-0617).
        assertEquals(listOf(source.id, source.id), fixture.cancelled)
    }
    @Test fun remove_account_keeps_enabled_source_and_rechecks_access_on_next_request() = runTest {
        val fixture = Fixture()
        val source = fixture.add()
        fixture.status.recordSuccess("a", source.id, "patron", 10)
        fixture.registry.clearCredentials(source.id)
        assertEquals(source, fixture.registry.getServer(source.id))
        assertNull(fixture.credentials.get("a", source.id))
        // Last verified access is historical until a real request, never a synthetic login.
        assertEquals(ServerAccessState.SignedIn("patron"), fixture.status.get("a", source.id).access)
        fixture.status.recordSuccess("a", source.id, null, 20)
        assertEquals(ServerAccessState.Public, fixture.status.get("a", source.id).access)
        fixture.status.recordFailure("a", source.id, CatalogueErrorKind.SignInNeeded, 30, true)
        assertEquals(ServerAccessState.SignInNeeded, fixture.status.get("a", source.id).access)
    }
    @Test fun remove_catalogue_clears_account_work_and_persisted_status_without_book_mutations() = runTest {
        val fixture = Fixture()
        val source = fixture.add()
        fixture.status.recordFailure("a", source.id, CatalogueErrorKind.SignInNeeded, 10, true)
        fixture.registry.removeServer(source.id)
        assertNull(fixture.registry.getServer(source.id))
        assertNull(fixture.credentials.get("a", source.id))
        assertEquals(CatalogueAccessStatus(), fixture.status.get("a", source.id))
        // Twice: before the change and after it, for work begun in between (the registry's lock is not held meanwhile, QA-BUG-0617).
        assertEquals(listOf(source.id, source.id), fixture.cancelled)
        assertTrue(registryWithOwnStores(fixture.preferences, RegistryUser("a")).getAllServers().isEmpty())
    }
    @Test fun existing_server_deactivation_still_only_clears_bearer_credentials() = runTest {
        val fixture = Fixture()
        val source = fixture.registry.addServerWithId("library", "Library", ServerType.Storyteller, "https://library.example")
        fixture.registry.saveCredentials(ServerCredentials(source.id, "user", "token"))
        fixture.registry.deactivateServer(source.id)
        assertEquals(source, fixture.registry.getServer(source.id))
        assertNull(fixture.registry.getCredentials(source.id))
        assertTrue(fixture.cancelled.isEmpty())
    }
    @Test fun registration_cannot_retarget_an_existing_catalogue_id() = runTest {
        val fixture = Fixture()
        val source = fixture.add()
        assertFailsWith<IllegalStateException> { fixture.registry.addServerWithId(source.id, "Other", ServerType.Opds, "https://other.example/") }
        assertEquals(source, fixture.registry.getServer(source.id))
        assertNotNull(fixture.credentials.get("a", source.id))
    }

    @Test fun saving_other_account_details_cancels_work_before_they_are_stored() = runTest {
        val preferences = InMemoryPreferences()
        val credentials = OpdsCredentialStoreImpl(preferences)
        val storedWhenCancelled = mutableListOf<OpdsAccountDetails?>()
        val controller = object : CatalogueWorkController {
            override suspend fun cancel(profileId: String, sourceId: String) { storedWhenCancelled += credentials.get(profileId, sourceId) }
        }
        val registry = ServerRegistryImpl(preferences, RegistryUser("a"), emptyList(), credentials, CatalogueAccessStoreImpl(preferences), listOf(controller))
        val source = registry.addServerWithId("source", "Books", ServerType.Opds, "https://books.example/opds/")
        credentials.save("a", source.id, OpdsAccountDetails("patron", ""))

        registry.saveAccount(source.id, OpdsAccountDetails("patron", "new password"))

        // Before they are stored, and once more after: nothing begun in between runs on under the new details.
        assertEquals(listOf<OpdsAccountDetails?>(OpdsAccountDetails("patron", ""), OpdsAccountDetails("patron", "new password")), storedWhenCancelled)
        assertEquals(OpdsAccountDetails("patron", "new password"), credentials.get("a", source.id))
        assertEquals(source.copy(accountName = "patron"), registry.getServer(source.id), "the config changes only by the user name kept for sync")
    }
    @Test fun saving_the_account_details_already_stored_cancels_nothing() = runTest {
        val fixture = Fixture()
        val source = fixture.add()
        fixture.registry.saveAccount(source.id, OpdsAccountDetails("patron", ""))
        assertTrue(fixture.cancelled.isEmpty())
    }
    @Test fun account_details_are_only_saved_for_a_registered_catalogue() = runTest {
        val fixture = Fixture()
        val library = fixture.registry.addServerWithId("library", "Library", ServerType.Storyteller, "https://library.example")
        assertFailsWith<IllegalStateException> { fixture.registry.saveAccount(library.id, OpdsAccountDetails("u", "p")) }
        assertFailsWith<IllegalStateException> { fixture.registry.saveAccount("unknown", OpdsAccountDetails("u", "p")) }
        assertNull(fixture.credentials.get("a", library.id))
        assertTrue(fixture.cancelled.isEmpty())
    }

    private class Fixture {
        val preferences = InMemoryPreferences()
        val credentials = OpdsCredentialStoreImpl(preferences)
        val status = CatalogueAccessStoreImpl(preferences)
        val cancelled = mutableListOf<String>()
        val controller = object : CatalogueWorkController { override suspend fun cancel(profileId: String, sourceId: String) { cancelled += sourceId } }
        val registry = ServerRegistryImpl(preferences, RegistryUser("a"), emptyList(), credentials, status, listOf(controller))
        suspend fun add(): ServerConfig {
            val source = registry.addServerWithId("source", "Books", ServerType.Opds, "https://books.example/opds/")
            credentials.save("a", source.id, OpdsAccountDetails("patron", ""))
            return source
        }
    }
}

package com.retro99.settings.ui.servers

import com.retro99.analytics.api.DiagnosticContext
import com.retro99.analytics.testing.RecordingAnalytics
import com.retro99.base.server.LOCAL_SERVER_ID
import com.retro99.catalogue.ui.settings.CatalogueSettingsGateway
import com.retro99.catalogue.ui.settings.CatalogueSettingsSource
import com.retro99.catalogue.ui.add.CatalogueValidation
import com.retro99.server.api.AuthError
import com.retro99.server.api.CatalogueAccessProvider
import com.retro99.server.api.CatalogueSourceStatus
import com.retro99.server.api.ServerAuthState
import com.retro99.server.api.ServerConfig
import com.retro99.server.api.ServerCredentials
import com.retro99.server.api.ServerRegistry
import com.retro99.server.api.ServerType
import com.retro99.server.api.OpdsAccountDetails
import com.retro99.auth.domain.usecase.LogoutUseCase
import com.retro99.database.api.DatabaseCleaner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * "Sign out of everything" must silence the audio of every server it signs out of, and leave
 * a local book reading: the local library is never signed out (QA-BUG-0049, decision 4).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SignOutEverythingPlaybackTest {

    private val local = ServerConfig(LOCAL_SERVER_ID, "This device", ServerType.Local, "", 0)
    private val storyteller =
        ServerConfig("storyteller", "Storyteller", ServerType.Storyteller, "https://s.example/", 0)
    private val audiobookshelf =
        ServerConfig("abs", "Audiobookshelf", ServerType.Audiobookshelf, "https://a.example/", 0)

    @BeforeTest
    fun setUp() {
        // BaseViewModel's viewModelScope is a main-dispatcher scope.
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun signing_out_of_everything_stops_the_audio_of_every_remote_server() = runTest {
        val stopped = mutableListOf<String>()
        val registry = FakeServerRegistry(listOf(local, storyteller, audiobookshelf))

        viewModel(registry) { serverId, _ -> stopped += serverId }
            .onIntent(ServerManagementIntent.OnSignOutEverything())

        assertEquals(listOf("storyteller", "abs"), stopped)
        assertEquals(listOf("storyteller", "abs"), registry.cleared)
    }

    @Test
    fun signing_out_of_everything_never_stops_a_local_book() = runTest {
        val stopped = mutableListOf<String>()
        val registry = FakeServerRegistry(listOf(local))

        viewModel(registry) { serverId, _ -> stopped += serverId }
            .onIntent(ServerManagementIntent.OnSignOutEverything())

        assertEquals(emptyList(), stopped)
        assertEquals(emptyList(), registry.cleared)
    }

    @Test
    fun bulk_sign_out_stays_available_when_cloud_cannot_refresh() = runTest {
        val cloud = ServerConfig("cloud", "Parrot Cloud", ServerType.ParrotCloud, "", 0)
        val auth = MutableStateFlow<Map<String, ServerAuthState>>(
            mapOf(cloud.id to ServerAuthState.AuthenticationFailed(cloud.id, AuthError.TokenRefreshFailed, 0)),
        )
        val model = viewModel(FakeServerRegistry(listOf(local, cloud), authStates = auth)) { _, _ -> }

        assertTrue(model.viewState.value.canSignOutEverything)
        auth.value = mapOf(cloud.id to ServerAuthState.NotAuthenticated(cloud.id))
        assertFalse(model.viewState.value.canSignOutEverything)
    }

    /** J1: Settings goes through the one sign-out rule, which also stops and removes copies between servers. */
    @Test
    fun signing_out_of_everything_clears_the_copies_before_the_sign_ins() = runTest {
        val events = mutableListOf<String>()
        val registry = FakeServerRegistry(listOf(local, storyteller), events)
        val cleaner = object : DatabaseCleaner { override suspend fun clearAllData() { events += "cleared" } }

        viewModel(registry, cleaner) { serverId, _ -> events += "stop:$serverId" }
            .onIntent(ServerManagementIntent.OnSignOutEverything())

        assertEquals(listOf("stop:storyteller", "cleared", "credentials:storyteller"), events)
    }

    /** Only that server's copies stop, before its sign-in goes; nothing else is cleared. */
    @Test
    fun signing_out_of_one_server_clears_only_its_copies_before_its_sign_in() = runTest {
        val events = mutableListOf<String>()
        val registry = FakeServerRegistry(listOf(local, storyteller), events)
        val cleaner = object : DatabaseCleaner {
            override suspend fun clearAllData() { events += "cleared" }
            override suspend fun clearDataForServer(serverId: String) { events += "cleared:$serverId" }
        }

        viewModel(registry, cleaner) { serverId, _ -> events += "stop:$serverId" }
            .onIntent(ServerManagementIntent.OnLogoutClick(storyteller.id, storyteller.type))

        assertEquals(listOf("stop:storyteller", "cleared:storyteller", "credentials:storyteller"), events)
    }

    @Test
    fun signing_out_of_one_server_still_clears_its_sign_in_when_its_copies_cannot_be_cleared() = runTest {
        val events = mutableListOf<String>()
        val registry = FakeServerRegistry(listOf(local, storyteller), events)
        val cleaner = object : DatabaseCleaner {
            override suspend fun clearAllData() { events += "cleared" }
            override suspend fun clearDataForServer(serverId: String) { throw IllegalStateException("staged file locked") }
        }

        viewModel(registry, cleaner) { serverId, _ -> events += "stop:$serverId" }
            .onIntent(ServerManagementIntent.OnLogoutClick(storyteller.id, storyteller.type))

        assertEquals(listOf("stop:storyteller", "credentials:storyteller"), events)
    }

    @Test
    fun removing_a_server_stops_its_audio_and_copies_before_it_is_removed() = runTest {
        val events = mutableListOf<String>()
        val registry = FakeServerRegistry(listOf(local, storyteller), events)
        val cleaner = object : DatabaseCleaner {
            override suspend fun clearAllData() { events += "cleared" }
            override suspend fun clearDataForServer(serverId: String) { events += "cleared:$serverId" }
        }

        viewModel(registry, cleaner) { serverId, _ -> events += "stop:$serverId" }
            .onIntent(ServerManagementIntent.OnRemoveClick(storyteller.id, storyteller.type))

        assertEquals(listOf("stop:storyteller", "cleared:storyteller", "credentials:storyteller", "remove:storyteller"), events)
    }

    /** QA-BUG-0187: the downloads become library books while the server is still signed in, before anything is cleared. */
    @Test
    fun removing_a_server_keeps_its_downloads_before_signing_out() = runTest {
        val events = mutableListOf<String>()
        val registry = FakeServerRegistry(listOf(local, storyteller), events)
        val cleaner = object : DatabaseCleaner {
            override suspend fun clearAllData() { events += "cleared" }
            override suspend fun clearDataForServer(serverId: String) { events += "cleared:$serverId" }
        }

        viewModel(registry, cleaner, keep = { serverId -> events += "keep:$serverId"; emptyList() }) { serverId, _ -> events += "stop:$serverId" }
            .onIntent(ServerManagementIntent.OnRemoveClick(storyteller.id, storyteller.type))

        assertEquals(listOf("stop:storyteller", "keep:storyteller", "cleared:storyteller", "credentials:storyteller", "remove:storyteller"), events)
    }

    @Test
    fun a_server_whose_downloads_could_not_be_kept_stays() = runTest {
        val events = mutableListOf<String>()
        val registry = FakeServerRegistry(listOf(local, storyteller), events)

        viewModel(registry, keep = { throw IllegalStateException("disk full") }) { serverId, _ -> events += "stop:$serverId" }
            .onIntent(ServerManagementIntent.OnRemoveClick(storyteller.id, storyteller.type))

        assertEquals(listOf("stop:storyteller"), events)
    }

    /** QA-BUG-0187: a download that could not be kept is named, and nothing is removed until the person says so. */
    @Test
    fun downloads_that_could_not_be_kept_are_named_before_anything_is_removed() = runTest {
        val events = mutableListOf<String>()
        val registry = FakeServerRegistry(listOf(local, storyteller), events)

        val model = viewModel(registry, keep = { serverId -> events += "keep:$serverId"; listOf("A Broken Book") }) { serverId, _ -> events += "stop:$serverId" }
        model.onIntent(ServerManagementIntent.OnRemoveClick(storyteller.id, storyteller.type))

        assertEquals(listOf("stop:storyteller", "keep:storyteller"), events)
        assertEquals(NotKeptDownloads(storyteller.id, storyteller.type, listOf("A Broken Book")), model.viewState.value.notKeptDownloads)
    }

    @Test
    fun removing_anyway_removes_the_server_after_the_question() = runTest {
        val events = mutableListOf<String>()
        val registry = FakeServerRegistry(listOf(local, storyteller), events)
        val model = viewModel(registry, keep = { listOf("A Broken Book") }) { serverId, _ -> events += "stop:$serverId" }
        model.onIntent(ServerManagementIntent.OnRemoveClick(storyteller.id, storyteller.type))

        model.onIntent(ServerManagementIntent.OnRemoveAnyway(storyteller.id, storyteller.type))

        assertEquals("remove:storyteller", events.last())
        assertEquals(null, model.viewState.value.notKeptDownloads)
    }

    /** Round 3: "Remove anyway" means those downloads go; they are deleted while the server is still known. */
    @Test
    fun removing_anyway_deletes_what_could_not_be_kept_before_signing_out() = runTest {
        val events = mutableListOf<String>()
        val registry = FakeServerRegistry(listOf(local, storyteller), events)
        val cleaner = object : DatabaseCleaner {
            override suspend fun clearAllData() { events += "cleared" }
            override suspend fun clearDataForServer(serverId: String) { events += "cleared:$serverId" }
        }
        val keep = object : com.retro99.server.api.KeepServerDownloads {
            override suspend fun keep(serverId: String) = listOf("A Broken Book")
            override suspend fun deleteNotKept(serverId: String): Boolean { events += "deleted:$serverId"; return true }
        }
        val model = viewModel(registry, cleaner, keep = keep) { serverId, _ -> events += "stop:$serverId" }
        model.onIntent(ServerManagementIntent.OnRemoveClick(storyteller.id, storyteller.type))
        assertEquals(false, "deleted:storyteller" in events, "nothing is deleted before the person answers")

        model.onIntent(ServerManagementIntent.OnRemoveAnyway(storyteller.id, storyteller.type))

        assertEquals(listOf("deleted:storyteller", "cleared:storyteller", "credentials:storyteller", "remove:storyteller"), events.takeLast(4))
    }

    /** Round 4: files that could not be deleted do not stop the removal; one plain message says so. */
    @Test
    fun files_that_could_not_be_deleted_are_told_once_and_the_server_still_goes() = runTest {
        val events = mutableListOf<String>()
        val registry = FakeServerRegistry(listOf(local, storyteller), events)
        val keep = object : com.retro99.server.api.KeepServerDownloads {
            override suspend fun keep(serverId: String) = listOf("A Broken Book")
            override suspend fun deleteNotKept(serverId: String) = false
        }
        val model = viewModel(registry, keep = keep) { serverId, _ -> events += "stop:$serverId" }
        model.onIntent(ServerManagementIntent.OnRemoveClick(storyteller.id, storyteller.type))

        model.onIntent(ServerManagementIntent.OnRemoveAnyway(storyteller.id, storyteller.type))

        assertEquals("remove:storyteller", events.last())
        assertEquals(true, model.viewState.value.downloadsNotDeleted)
        model.onIntent(ServerManagementIntent.DownloadsNotDeletedShown)
        assertEquals(false, model.viewState.value.downloadsNotDeleted)
    }

    @Test
    fun cancelling_the_question_keeps_the_server() = runTest {
        val events = mutableListOf<String>()
        val registry = FakeServerRegistry(listOf(local, storyteller), events)
        val model = viewModel(registry, keep = { listOf("A Broken Book") }) { serverId, _ -> events += "stop:$serverId" }
        model.onIntent(ServerManagementIntent.OnRemoveClick(storyteller.id, storyteller.type))

        model.onIntent(ServerManagementIntent.OnKeepServer)

        assertEquals(null, model.viewState.value.notKeptDownloads)
        assertEquals(false, "remove:storyteller" in events)
    }

    private fun viewModel(
        registry: FakeServerRegistry,
        cleaner: DatabaseCleaner = object : DatabaseCleaner { override suspend fun clearAllData() {} },
        keep: com.retro99.server.api.KeepServerDownloads = com.retro99.server.api.KeepServerDownloads { emptyList() },
        stopPlaybackForServer: (String, DiagnosticContext) -> Unit,
    ) = ServerManagementViewModel(
        keepServerDownloads = keep,
        deviceOnline = com.retro99.server.api.DeviceOnline { true },
        serverRegistry = registry,
        analytics = RecordingAnalytics(),
        catalogueAccessProvider = object : CatalogueAccessProvider {
            override fun observeSources(): Flow<List<CatalogueSourceStatus>> = emptyFlow()
        },
        catalogueSettings = UnusedCatalogueSettings,
        addressChecker = AcceptsEveryAddress,
        logout = LogoutUseCase(registry, cleaner, com.retro99.preferences.testing.InMemoryPreferences()),
        onNavigateToLogin = { _, _ -> },
        stopPlaybackForServer = stopPlaybackForServer,
    )

    private class FakeServerRegistry(
        private val servers: List<ServerConfig>,
        private val events: MutableList<String> = mutableListOf(),
        private val authStates: Flow<Map<String, ServerAuthState>> = flowOf(emptyMap()),
    ) : ServerRegistry {
        val cleared = mutableListOf<String>()
        override fun observeAllServers(): Flow<List<ServerConfig>> = flowOf(servers)
        override suspend fun getAllServers(): List<ServerConfig> = servers
        override suspend fun clearCredentials(serverId: String) { cleared += serverId; events += "credentials:$serverId" }
        override fun observeAllAuthStates(): Flow<Map<String, ServerAuthState>> = authStates
        override suspend fun getServer(serverId: String) = servers.find { it.id == serverId }
        override fun observeAuthenticatedServers(): Flow<List<ServerConfig>> = flowOf(servers)
        override suspend fun getAuthenticatedServers(): List<ServerConfig> = servers
        override suspend fun addServer(name: String, type: ServerType, baseUrl: String, instanceIds: List<String>): ServerConfig = error("unused")
        override suspend fun addServerWithId(id: String, name: String, type: ServerType, baseUrl: String): ServerConfig = error("unused")
        override suspend fun updateServer(config: ServerConfig) = error("unused")
        override suspend fun removeServer(serverId: String) { events += "remove:$serverId" }
        override fun observeAuthState(serverId: String): Flow<ServerAuthState> = error("unused")
        override suspend fun isAuthenticated(serverId: String) = false
        override suspend fun saveCredentials(credentials: ServerCredentials) = error("unused")
        override suspend fun getCredentials(serverId: String): ServerCredentials? = null
        override suspend fun clearAllCredentials() = error("unused")
        override suspend fun deactivateServer(serverId: String) = error("unused")
    }

    private object UnusedCatalogueSettings : CatalogueSettingsGateway {
        override fun observeSource(sourceId: String): Flow<CatalogueSettingsSource?> = error("unused")
        override suspend fun existingAddresses(profileId: String, sourceId: String): Set<String> = error("unused")
        override suspend fun updateAddress(
            source: CatalogueSettingsSource,
            address: String,
            account: OpdsAccountDetails?,
            validation: CatalogueValidation,
        ) = error("unused")
        override suspend fun saveAccount(source: CatalogueSettingsSource, account: OpdsAccountDetails) = error("unused")
        override suspend fun removeAccount(source: CatalogueSettingsSource) = error("unused")
        override suspend fun setEnabled(source: CatalogueSettingsSource, enabled: Boolean) = error("unused")
        override suspend fun countBooks(source: CatalogueSettingsSource): Long = error("unused")
        override suspend fun removeCatalogue(source: CatalogueSettingsSource) = error("unused")
        override suspend fun retry(source: CatalogueSettingsSource) = error("unused")
    }
}

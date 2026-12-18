package com.retro99.settings.ui.servers

import com.retro99.analytics.testing.RecordingAnalytics
import com.retro99.catalogue.ui.add.CatalogueValidation
import com.retro99.catalogue.ui.settings.CatalogueSettingsGateway
import com.retro99.catalogue.ui.settings.CatalogueSettingsSource
import com.retro99.server.api.OpdsAccountDetails
import com.retro99.server.api.CatalogueAccessProvider
import com.retro99.server.api.CatalogueSourceStatus
import com.retro99.server.api.DuplicateServerException
import com.retro99.server.api.ServerAuthState
import com.retro99.server.api.ServerConfig
import com.retro99.server.api.ServerCredentials
import com.retro99.server.api.ServerRegistry
import com.retro99.server.api.ServerType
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
import kotlin.test.assertNull

/** An add or an address change that lands on an entry already in Parrot opens that entry. */
@OptIn(ExperimentalCoroutinesApi::class)
class AlreadyAddedServerTest {

    private val home = ServerConfig("home", "Audiobookshelf", ServerType.Audiobookshelf, "http://10.0.2.2:13378", 0)
    private val other = ServerConfig("other", "Audiobookshelf", ServerType.Audiobookshelf, "http://10.0.2.2:8807", 0)

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun changing_an_address_to_another_entrys_opens_that_entry_and_changes_nothing() = runTest {
        val registry = Registry(listOf(home, other))
        val viewModel = viewModel(registry)

        viewModel.onIntent(ServerManagementIntent.OnChangeAddress("other", "http://10.0.2.2:13378/"))

        assertEquals("home", viewModel.viewState.value.alreadyAddedServerId)
        assertEquals(listOf(home, other), registry.servers.value)
        viewModel.onIntent(ServerManagementIntent.AlreadyAddedServerShown)
        assertNull(viewModel.viewState.value.alreadyAddedServerId)
    }

    @Test
    fun an_add_refused_as_a_duplicate_opens_the_existing_entry() = runTest {
        val viewModel = viewModel(Registry(listOf(home)))

        viewModel.onIntent(ServerManagementIntent.ShowAlreadyAddedServer("home"))

        assertEquals("home", viewModel.viewState.value.alreadyAddedServerId)
    }

    private fun viewModel(registry: ServerRegistry) = ServerManagementViewModel(
        serverRegistry = registry,
        analytics = RecordingAnalytics(),
        catalogueAccessProvider = object : CatalogueAccessProvider {
            override fun observeSources(): Flow<List<CatalogueSourceStatus>> = emptyFlow()
        },
        catalogueSettings = UnusedCatalogueSettings,
        keepServerDownloads = { emptyList() },
        deviceOnline = com.retro99.server.api.DeviceOnline { true },
        addressChecker = AcceptsEveryAddress,
        logout = LogoutUseCase(registry, object : DatabaseCleaner {
            override suspend fun clearAllData() = error("unused")
        }, com.retro99.preferences.testing.InMemoryPreferences()),
        onNavigateToLogin = { _, _ -> },
        stopPlaybackForServer = { _, _ -> },
    )

    /** Refuses an address another entry of the same type has, as ServerRegistryImpl does. */
    private class Registry(initial: List<ServerConfig>) : ServerRegistry {
        val servers = MutableStateFlow(initial)
        override fun observeAllServers(): Flow<List<ServerConfig>> = servers
        override suspend fun getAllServers(): List<ServerConfig> = servers.value
        override fun observeAllAuthStates(): Flow<Map<String, ServerAuthState>> = flowOf(emptyMap())
        override suspend fun getServer(serverId: String) = servers.value.find { it.id == serverId }
        override suspend fun updateServer(config: ServerConfig) {
            servers.value.firstOrNull { it.id != config.id && it.baseUrl == config.baseUrl.trimEnd('/') }
                ?.let { throw DuplicateServerException(it.id) }
            servers.value = servers.value.map { if (it.id == config.id) config else it }
        }
        override fun observeAuthenticatedServers(): Flow<List<ServerConfig>> = servers
        override suspend fun getAuthenticatedServers(): List<ServerConfig> = servers.value
        override suspend fun addServer(name: String, type: ServerType, baseUrl: String, instanceIds: List<String>): ServerConfig = error("unused")
        override suspend fun addServerWithId(id: String, name: String, type: ServerType, baseUrl: String): ServerConfig = error("unused")
        override suspend fun removeServer(serverId: String) = error("unused")
        override fun observeAuthState(serverId: String): Flow<ServerAuthState> = error("unused")
        override suspend fun isAuthenticated(serverId: String) = false
        override suspend fun saveCredentials(credentials: ServerCredentials) = error("unused")
        override suspend fun getCredentials(serverId: String): ServerCredentials? = null
        override suspend fun clearCredentials(serverId: String) = error("unused")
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

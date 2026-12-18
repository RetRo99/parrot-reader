package com.retro99.settings.ui.servers

import com.retro99.analytics.testing.RecordingAnalytics
import com.retro99.auth.domain.usecase.LogoutUseCase
import com.retro99.catalogue.ui.add.CatalogueValidation
import com.retro99.catalogue.ui.settings.CatalogueSettingsGateway
import com.retro99.catalogue.ui.settings.CatalogueSettingsSource
import com.retro99.database.api.DatabaseCleaner
import com.retro99.server.api.CatalogueAccessProvider
import com.retro99.server.api.CatalogueSourceStatus
import com.retro99.server.api.OpdsAccountDetails
import com.retro99.server.api.ServerAuthState
import com.retro99.server.api.ServerConfig
import com.retro99.server.api.ServerCredentials
import com.retro99.server.api.ServerRegistry
import com.retro99.server.api.ServerType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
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

/** Settings > Servers lists the servers a person browses books on. KOReader sync holds none. */
@OptIn(ExperimentalCoroutinesApi::class)
class KosyncHiddenFromServersTest {

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun every_server_type_that_holds_no_books_is_missing_from_the_servers_list() = runTest {
        val servers = ServerType.entries.map { type -> ServerConfig(type.identifier, type.displayName, type, "https://example.org/${type.identifier}", 0) }
        val viewModel = viewModel(Registry(servers))

        val listed = viewModel.viewState.value.servers.map { it.server.type }.toSet()

        assertEquals(setOf(ServerType.Storyteller, ServerType.Audiobookshelf, ServerType.ParrotCloud, ServerType.Dropbox), listed)
    }

    private fun viewModel(registry: ServerRegistry) = ServerManagementViewModel(
        serverRegistry = registry,
        analytics = RecordingAnalytics(),
        catalogueAccessProvider = object : CatalogueAccessProvider {
            override fun observeSources(): Flow<List<com.retro99.server.api.CatalogueSourceStatus>> = emptyFlow()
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

    private class Registry(private val servers: List<ServerConfig>) : ServerRegistry {
        override fun observeAllServers(): Flow<List<ServerConfig>> = flowOf(servers)
        override suspend fun getAllServers(): List<ServerConfig> = servers
        override fun observeAllAuthStates(): Flow<Map<String, ServerAuthState>> = flowOf(emptyMap())
        override suspend fun getServer(serverId: String) = servers.find { it.id == serverId }
        override suspend fun updateServer(config: ServerConfig) = error("unused")
        override fun observeAuthenticatedServers(): Flow<List<ServerConfig>> = flowOf(servers)
        override suspend fun getAuthenticatedServers(): List<ServerConfig> = servers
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

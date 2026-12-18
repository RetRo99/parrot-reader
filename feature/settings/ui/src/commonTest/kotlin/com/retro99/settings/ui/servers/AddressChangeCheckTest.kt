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
import com.retro99.server.api.ServerProbeOutcome
import com.retro99.server.api.ServerRegistry
import com.retro99.server.api.ServerType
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

/** QA-BUG-0183: a new address is checked before it replaces the saved one. */
@OptIn(ExperimentalCoroutinesApi::class)
class AddressChangeCheckTest {
    private val home = ServerConfig("home", "Audiobookshelf", ServerType.Audiobookshelf, "http://10.0.2.2:13378", 0)

    @BeforeTest fun setUp() { Dispatchers.setMain(UnconfinedTestDispatcher()) }
    @AfterTest fun tearDown() { Dispatchers.resetMain() }

    @Test
    fun an_address_nothing_answers_at_waits_for_the_persons_word_and_is_saved_on_yes() = runTest {
        val registry = Registry(listOf(home))
        val viewModel = viewModel(registry, ServerProbeOutcome.Unreachable)

        viewModel.onIntent(ServerManagementIntent.OnChangeAddress("home", "10.0.2.2:1"))

        assertEquals(listOf(home), registry.servers.value)
        assertNull(viewModel.viewState.value.addressRejectedServerId)
        assertEquals(PendingServerAddress("home", "https://10.0.2.2:1"), viewModel.viewState.value.addressUnreachable)
        viewModel.onIntent(ServerManagementIntent.ConfirmUnreachableAddress)
        assertEquals("https://10.0.2.2:1", registry.servers.value.single().baseUrl)
        assertNull(viewModel.viewState.value.addressUnreachable)
    }

    @Test
    fun saying_no_to_an_unreachable_address_changes_nothing() = runTest {
        val registry = Registry(listOf(home))
        val viewModel = viewModel(registry, ServerProbeOutcome.Unreachable)
        viewModel.onIntent(ServerManagementIntent.OnChangeAddress("home", "10.0.2.2:1"))
        viewModel.onIntent(ServerManagementIntent.DismissUnreachableAddress)
        assertEquals(listOf(home), registry.servers.value)
        assertNull(viewModel.viewState.value.addressUnreachable)
    }

    @Test
    fun an_address_that_answers_as_another_kind_of_server_is_not_saved() = runTest {
        val registry = Registry(listOf(home))
        val viewModel = viewModel(registry, ServerProbeOutcome.Mismatch)

        viewModel.onIntent(ServerManagementIntent.OnChangeAddress("home", "https://example.org"))

        assertEquals(listOf(home), registry.servers.value)
        assertEquals("home", viewModel.viewState.value.addressRejectedServerId)
    }

    @Test
    fun an_address_the_server_answers_at_is_saved_normalised() = runTest {
        val registry = Registry(listOf(home))
        val viewModel = viewModel(registry, ServerProbeOutcome.Match())

        viewModel.onIntent(ServerManagementIntent.OnChangeAddress("home", "abs.example.org/"))

        assertEquals("https://abs.example.org", registry.servers.value.single().baseUrl)
        assertNull(viewModel.viewState.value.addressRejectedServerId)
    }

    private fun viewModel(registry: ServerRegistry, outcome: ServerProbeOutcome) = ServerManagementViewModel(
        serverRegistry = registry,
        analytics = RecordingAnalytics(),
        catalogueAccessProvider = object : CatalogueAccessProvider {
            override fun observeSources(): Flow<List<CatalogueSourceStatus>> = emptyFlow()
        },
        catalogueSettings = UnusedGateway,
        addressChecker = ServerAddressChecker { _, _ -> outcome },
        keepServerDownloads = { emptyList() },
        deviceOnline = com.retro99.server.api.DeviceOnline { true },
        logout = LogoutUseCase(registry, object : DatabaseCleaner {
            override suspend fun clearAllData() = error("unused")
        }, com.retro99.preferences.testing.InMemoryPreferences()),
        onNavigateToLogin = { _, _ -> },
        stopPlaybackForServer = { _, _ -> },
    )

    private class Registry(initial: List<ServerConfig>) : ServerRegistry {
        val servers = MutableStateFlow(initial)
        override fun observeAllServers(): Flow<List<ServerConfig>> = servers
        override suspend fun getAllServers(): List<ServerConfig> = servers.value
        override fun observeAllAuthStates(): Flow<Map<String, ServerAuthState>> = flowOf(emptyMap())
        override suspend fun getServer(serverId: String) = servers.value.find { it.id == serverId }
        override suspend fun updateServer(config: ServerConfig) { servers.value = servers.value.map { if (it.id == config.id) config else it } }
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

    private object UnusedGateway : CatalogueSettingsGateway {
        override fun observeSource(sourceId: String): Flow<CatalogueSettingsSource?> = error("unused")
        override suspend fun existingAddresses(profileId: String, sourceId: String): Set<String> = error("unused")
        override suspend fun updateAddress(source: CatalogueSettingsSource, address: String, account: OpdsAccountDetails?, validation: CatalogueValidation) = error("unused")
        override suspend fun saveAccount(source: CatalogueSettingsSource, account: OpdsAccountDetails) = error("unused")
        override suspend fun removeAccount(source: CatalogueSettingsSource) = error("unused")
        override suspend fun setEnabled(source: CatalogueSettingsSource, enabled: Boolean) = error("unused")
        override suspend fun countBooks(source: CatalogueSettingsSource): Long = error("unused")
        override suspend fun removeCatalogue(source: CatalogueSettingsSource) = error("unused")
        override suspend fun retry(source: CatalogueSettingsSource) = error("unused")
    }
}

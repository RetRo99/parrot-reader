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
import com.retro99.settings.ui.servers.model.ServerUiModel
import com.retro99.settings.ui.servers.model.ServerWithStatusUiModel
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

/** QA-BUG-0427: a dead server showed a green "Connected" in Settings > Libraries. */
@OptIn(ExperimentalCoroutinesApi::class)
class ServerReachabilityTest {
    private val home = ServerConfig("home", "Audiobookshelf", ServerType.Audiobookshelf, "http://10.0.2.2:13392", 0)
    private val signedIn = mapOf("home" to ServerAuthState.Authenticated("home", "parrot-test", 0L))

    @BeforeTest fun setUp() { Dispatchers.setMain(UnconfinedTestDispatcher()) }
    @AfterTest fun tearDown() { Dispatchers.resetMain() }

    @Test
    fun `a signed in server that nothing answers at is not reachable`() = runTest {
        val viewModel = viewModel(ServerProbeOutcome.Unreachable)
        assertEquals(setOf("home"), viewModel.viewState.value.unreachableServerIds)
    }

    @Test
    fun `a server that answers is not marked`() = runTest {
        assertTrue(viewModel(ServerProbeOutcome.Match()).viewState.value.unreachableServerIds.isEmpty())
    }

    @Test
    fun `checking again clears the mark once the server answers`() = runTest {
        var outcome: ServerProbeOutcome = ServerProbeOutcome.Unreachable
        val viewModel = viewModel { outcome }
        assertEquals(setOf("home"), viewModel.viewState.value.unreachableServerIds)
        outcome = ServerProbeOutcome.Match()
        viewModel.onIntent(ServerManagementIntent.OnRecheckServer("home"))
        assertTrue(viewModel.viewState.value.unreachableServerIds.isEmpty())
    }

    @Test
    fun `a signed out server is not checked`() = runTest {
        var asked = false
        viewModel(auth = emptyMap()) { asked = true; ServerProbeOutcome.Unreachable }
        assertFalse(asked)
    }

    @Test
    fun `an unreachable signed in server shows not reachable and a signed out one still shows signed out`() {
        val ui = ServerUiModel("home", "ABS", ServerType.Audiobookshelf, "http://10.0.2.2:13392")
        val connected = ServerWithStatusUiModel(ui, ServerAuthState.Authenticated("home", "parrot-test", 0L))
        assertEquals(ServerStatus.NotReachable, connected.toStatus(loginFailed = false, unreachable = true))
        assertEquals(ServerStatus.Connected("parrot-test"), connected.toStatus(loginFailed = false, unreachable = false))
        val out = ServerWithStatusUiModel(ui, ServerAuthState.NotAuthenticated("home"))
        assertEquals(ServerStatus.SignedOut, out.toStatus(loginFailed = false, unreachable = true))
        assertFalse(ServerStatus.NotReachable.offersSignIn(ServerType.Audiobookshelf))
    }

    // A login proxy answers 401 or 403 to a request it does not know: the server is there, not "not reachable".
    @Test
    fun `a server that answers but not as this kind of server is not marked`() = runTest {
        assertTrue(viewModel(ServerProbeOutcome.Mismatch).viewState.value.unreachableServerIds.isEmpty())
    }

    @Test
    fun `no answer while the device is offline says offline and not not reachable`() = runTest {
        online = false
        val state = viewModel(ServerProbeOutcome.Unreachable).viewState.value
        assertEquals(setOf("home"), state.offlineServerIds)
        val ui = ServerUiModel("home", "ABS", ServerType.Audiobookshelf, "http://10.0.2.2:13392")
        val connected = ServerWithStatusUiModel(ui, ServerAuthState.Authenticated("home", "parrot-test", 0L))
        assertEquals(ServerStatus.Offline, connected.toStatus(loginFailed = false, unreachable = true, offline = true))
        assertFalse(ServerStatus.Offline.offersSignIn(ServerType.Audiobookshelf))
    }

    @Test
    fun `no answer while the device is online is not offline`() = runTest {
        val state = viewModel(ServerProbeOutcome.Unreachable).viewState.value
        assertTrue(state.offlineServerIds.isEmpty())
    }

    private fun viewModel(outcome: ServerProbeOutcome) = viewModel { outcome }

    private var online = true

    private fun viewModel(auth: Map<String, ServerAuthState> = signedIn, outcome: () -> ServerProbeOutcome) = ServerManagementViewModel(
        serverRegistry = Registry(listOf(home), auth),
        analytics = RecordingAnalytics(),
        catalogueAccessProvider = object : CatalogueAccessProvider {
            override fun observeSources(): Flow<List<CatalogueSourceStatus>> = emptyFlow()
        },
        catalogueSettings = UnusedGateway,
        addressChecker = ServerAddressChecker { _, _ -> outcome() },
        keepServerDownloads = { emptyList() },
        deviceOnline = com.retro99.server.api.DeviceOnline { online },
        logout = LogoutUseCase(Registry(listOf(home), auth), object : DatabaseCleaner {
            override suspend fun clearAllData() = error("unused")
        }, com.retro99.preferences.testing.InMemoryPreferences()),
        onNavigateToLogin = { _, _ -> },
        stopPlaybackForServer = { _, _ -> },
    )

    private class Registry(initial: List<ServerConfig>, private val auth: Map<String, ServerAuthState>) : ServerRegistry {
        val servers = MutableStateFlow(initial)
        override fun observeAllServers(): Flow<List<ServerConfig>> = servers
        override suspend fun getAllServers(): List<ServerConfig> = servers.value
        override fun observeAllAuthStates(): Flow<Map<String, ServerAuthState>> = flowOf(auth)
        override suspend fun getServer(serverId: String) = servers.value.find { it.id == serverId }
        override suspend fun updateServer(config: ServerConfig) = error("unused")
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

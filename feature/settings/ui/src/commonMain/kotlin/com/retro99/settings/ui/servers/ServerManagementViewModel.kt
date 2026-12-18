package com.retro99.settings.ui.servers

import com.retro99.base.server.isCatalogue
import androidx.lifecycle.viewModelScope
import com.retro99.analytics.api.Analytics
import com.retro99.analytics.api.DiagnosticContext
import com.retro99.analytics.api.ServerManagementAnalyticsEvent
import com.retro99.base.ui.BaseViewModel
import com.retro99.catalogue.ui.settings.CatalogueSettingsGateway
import com.retro99.auth.domain.usecase.LogoutUseCase
import kotlinx.coroutines.flow.first
import com.retro99.server.api.ServerAuthState
import com.retro99.server.api.ServerConfig
import com.retro99.server.api.DuplicateServerException
import com.retro99.server.api.KeepServerDownloads
import com.retro99.server.api.ServerRegistry
import com.retro99.server.api.ServerProbeOutcome
import com.retro99.server.api.ServerType
import com.retro99.server.api.CatalogueAccessProvider
import com.retro99.server.api.getCapabilities
import com.retro99.settings.ui.servers.model.ServerWithStatusUiModel
import com.retro99.settings.ui.servers.model.toUiModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import org.koin.core.annotation.InjectedParam
import org.koin.core.annotation.KoinViewModel
import org.koin.core.annotation.Provided
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

@KoinViewModel
class ServerManagementViewModel(
    @Provided private val serverRegistry: ServerRegistry,
    @Provided private val analytics: Analytics,
    @Provided private val catalogueAccessProvider: CatalogueAccessProvider,
    @Provided private val catalogueSettings: CatalogueSettingsGateway,
    @Provided private val addressChecker: ServerAddressChecker,
    @Provided private val logout: LogoutUseCase,
    @Provided private val keepServerDownloads: KeepServerDownloads,
    @Provided private val deviceOnline: com.retro99.server.api.DeviceOnline,
    @InjectedParam private val onNavigateToLogin: (String?, Boolean) -> Unit,
    @InjectedParam private val stopPlaybackForServer: (String, DiagnosticContext) -> Unit,
) : BaseViewModel<ServerManagementViewState, ServerManagementIntent>(ServerManagementViewState()) {

    /** Servers asked since this screen opened, so a list refresh does not ask them all again. */
    private val asked = mutableSetOf<String>()

    init {
        viewModelScope.launch {
            catalogueAccessProvider.observeSources().collect { sources ->
                updateState {
                    it.copy(
                        catalogueSources = sources.map { source -> mapCatalogueSource(source.config, source.status) },
                        hasCatalogueAccountToSignOut = sources.any { source -> source.hasSavedAccount },
                    )
                }
            }
        }
        observeServers()
    }

    override fun onIntent(intent: ServerManagementIntent) {
        when (intent) {
            is ServerManagementIntent.OnSignOutEverything -> signOutEverything(intent)
            is ServerManagementIntent.OnRecheckServer ->
                viewState.value.servers.firstOrNull { it.server.id == intent.serverId }?.let { checkReachability(it.server.id, it.server.type, it.server.baseUrl) }
            is ServerManagementIntent.OnTurnOnCatalogue -> catalogueAction(intent.sourceId, turnOn = true)
            is ServerManagementIntent.OnRetryCatalogue -> catalogueAction(intent.sourceId, turnOn = false)
            is ServerManagementIntent.OnLoginClick ->
                onLoginClick(intent.serverId, intent.serverType, intent.isRetry)
            is ServerManagementIntent.OnLogoutClick -> onLogoutClick(intent.serverId, intent.serverType)
            is ServerManagementIntent.OnRemoveClick -> onRemoveClick(intent.serverId, intent.serverType)
            is ServerManagementIntent.OnRemoveAnyway -> onRemoveClick(intent.serverId, intent.serverType, removeAnyway = true)
            ServerManagementIntent.OnKeepServer -> updateState { it.copy(notKeptDownloads = null) }
            ServerManagementIntent.DownloadsNotDeletedShown -> updateState { it.copy(downloadsNotDeleted = false) }
            is ServerManagementIntent.OnRenameServer -> updateServerConfig(intent.serverId) { config ->
                config.copy(name = intent.name.trim())
            }
            is ServerManagementIntent.OnChangeAddress -> updateServerConfig(intent.serverId) { config ->
                if (config.type.isCatalogue) return@updateServerConfig config.copy(baseUrl = intent.baseUrl)
                val address = normalizeServerAddress(intent.baseUrl)
                // Nothing is saved that does not answer as this kind of server (QA-BUG-0183).
                val outcome = if (address == config.baseUrl) ServerProbeOutcome.Match() else addressChecker.check(config.type, address)
                when (outcome) {
                    is ServerProbeOutcome.Match -> config.copy(baseUrl = address)
                    // Answers, but as another kind of server: refused with that reason.
                    ServerProbeOutcome.Mismatch -> { updateState { it.copy(addressRejectedServerId = config.id) }; null }
                    // Down or slow: the person decides whether to keep the address.
                    ServerProbeOutcome.Unreachable -> { updateState { it.copy(addressUnreachable = PendingServerAddress(config.id, address)) }; null }
                }
            }
            is ServerManagementIntent.OnChangeAccess -> updateServerConfig(intent.serverId) { config ->
                config.copy(headers = intent.headers, localAddress = intent.localAddress)
            }
            ServerManagementIntent.RetryFailedOperation -> retryFailedOperation()
            ServerManagementIntent.DismissOperationFailure -> dismissOperationFailure()
            ServerManagementIntent.RetryServerListLoad -> retryServerListLoad()
            ServerManagementIntent.OnAddServerClick -> {
                analytics.logEvent(ServerManagementAnalyticsEvent.ServerAddAttempted)
                onNavigateToLogin(null, false)
            }
            is ServerManagementIntent.ShowAlreadyAddedServer ->
                updateState { it.copy(alreadyAddedServerId = intent.serverId) }
            ServerManagementIntent.AlreadyAddedServerShown ->
                updateState { it.copy(alreadyAddedServerId = null) }
            ServerManagementIntent.ConfirmUnreachableAddress -> {
                val pending = viewState.value.addressUnreachable
                updateState { it.copy(addressUnreachable = null) }
                if (pending != null) updateServerConfig(pending.serverId) { config -> config.copy(baseUrl = pending.address) }
            }
            ServerManagementIntent.DismissUnreachableAddress -> updateState { it.copy(addressUnreachable = null) }
            ServerManagementIntent.AddressRejectionShown ->
                updateState { it.copy(addressRejectedServerId = null) }
        }
    }

    private fun observeServers(isRetry: Boolean = false) {
        // Catalogue state is not translated into ServerAuthState. Legacy cards remain
        // library-only; catalogue presentation/navigation is deliberately Phase 4.
        val source = flow {
            combine(
                serverRegistry.observeAllServers(),
                serverRegistry.observeAllAuthStates(),
            ) { servers, authStates ->
                servers
                    .filter { server -> server.type != ServerType.Local && !server.type.isCatalogue }
                    .map { server ->
                        ServerWithStatusUiModel(
                            server = server.toUiModel(),
                            authState = authStates[server.id] ?: ServerAuthState.NotAuthenticated(server.id),
                        )
                    }
            }
                .collect { emit(it) }
        }
        updateState {
            it.copy(
                isLoading = true,
                serverListLoadFailed = false,
            )
        }
        viewModelScope.launch {
            observeServerList(
                analytics = analytics,
                isRetry = isRetry,
                source = source,
                onValue = { serversWithStatus ->
                    val (libraryServers, syncServers) = serversWithStatus.partition { it.server.type.getCapabilities().contributesToLibrary }
                    checkNewlySignedInServers(libraryServers)
                    updateState {
                        it.copy(
                            isLoading = false,
                            serverListLoadFailed = false,
                            servers = libraryServers,
                            syncAccountsToSignOut = syncServers.mapNotNull { it.bulkSignOutAccount() },
                        )
                    }
                },
                onFailure = {
                    updateState {
                        it.copy(
                            isLoading = false,
                            serverListLoadFailed = true,
                        )
                    }
                },
            )
        }
    }

    private fun checkNewlySignedInServers(servers: List<ServerWithStatusUiModel>) {
        servers.filter { it.authState is ServerAuthState.Authenticated && it.server.type.canSignInFromServers() && asked.add(it.server.id) }
            .forEach { checkReachability(it.server.id, it.server.type, it.server.baseUrl) }
    }

    /** Asks the address whether it still answers: "Connected" must not stay green for a dead server (QA-BUG-0427). */
    private fun checkReachability(serverId: String, type: ServerType, baseUrl: String) {
        viewModelScope.launch {
            val unreachable = addressChecker.check(type, baseUrl) == ServerProbeOutcome.Unreachable
            // No answer with no network at all says nothing about the server: "Offline", not "Not reachable".
            val offline = unreachable && !deviceOnline.isOnline()
            updateState {
                it.copy(
                    unreachableServerIds = if (unreachable) it.unreachableServerIds + serverId else it.unreachableServerIds - serverId,
                    offlineServerIds = if (offline) it.offlineServerIds + serverId else it.offlineServerIds - serverId,
                )
            }
        }
    }

    private fun retryServerListLoad() {
        val state = currentViewState()
        if (!state.serverListLoadFailed || state.isLoading) return
        observeServers(isRetry = true)
    }

    private fun onLoginClick(serverId: String, serverType: ServerType, isRetry: Boolean) {
        if (serverType.getCapabilities().supportsCatalogueBrowsing) return
        analytics.logEvent(
            ServerManagementAnalyticsEvent.ServerLoginAttempted(
                serverType = serverType.identifier,
                isRetry = isRetry,
            ),
        )
        analytics.logBreadcrumb(
            DiagnosticContext(
                screen = "server_management",
                sourceScreen = "server_management",
                destinationScreen = "login",
                entryPoint = "server_card_login",
                action = "reauthenticate_server",
                operation = "existing_server_login",
                stage = "navigation",
                outcome = "started",
                serverType = serverType.identifier,
            ),
        )
        onNavigateToLogin(serverId, isRetry)
    }

    private var operationInProgress = false

    private fun signOutEverything(intent: ServerManagementIntent.OnSignOutEverything) {
        if (operationInProgress) return
        operationInProgress = true
        val signOutState = viewState.value
        updateState { it.copy(isOperationInProgress = true, bulkSignOutFailed = false, signedOutAccounts = null, signedOutCatalogues = false) }
        viewModelScope.launch {
            try {
                logout.logoutAll(intent.confirmedTarget, ::silenceServersSignedOutOfEverything)
                updateState { it.copy(signedOutAccounts = intent.confirmedAccounts ?: signOutState.accountsToSignOut, signedOutCatalogues = signOutState.hasCatalogueAccountToSignOut) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                updateState { it.copy(bulkSignOutFailed = true) }
            } finally {
                operationInProgress = false
                updateState { it.copy(isOperationInProgress = false) }
            }
        }
    }

    /**
     * "Sign out of everything" signs out of every remote server and never of the local
     * library, so the audio it stops is every remote server's and never a local book's
     * (QA-BUG-0049, decision 4). It goes through the same per-server rule as a single
     * logout: only one media session can be active, so at most one of these stops anything.
     */
    @OptIn(ExperimentalUuidApi::class)
    private suspend fun silenceServersSignedOutOfEverything() {
        val correlationId = Uuid.random().toString()
        serverRegistry.getAllServers()
            .filter { server -> server.type != ServerType.Local }
            .forEach { server ->
                stopPlaybackForServer(
                    server.id,
                    DiagnosticContext(
                        screen = "server_management",
                        action = "sign_out_everything",
                        operation = "server_logout_all",
                        stage = "started",
                        outcome = "started",
                        serverType = server.type.identifier,
                        correlationId = correlationId,
                    ),
                )
            }
    }

    private fun catalogueAction(sourceId: String, turnOn: Boolean) {
        if (operationInProgress) return
        operationInProgress = true
        updateState { it.copy(isOperationInProgress = true, catalogueOperationFailed = false) }
        viewModelScope.launch {
            try {
                val source = catalogueSettings.observeSource(sourceId).first() ?: return@launch
                if (turnOn) catalogueSettings.setEnabled(source, true) else catalogueSettings.retry(source)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                updateState { it.copy(catalogueOperationFailed = true) }
            } finally {
                operationInProgress = false
                updateState { it.copy(isOperationInProgress = false) }
            }
        }
    }

    private fun onLogoutClick(serverId: String, serverType: ServerType, isRetry: Boolean = false) {
        runMutation(
            serverId = serverId,
            serverType = serverType,
            operation = ServerManagementAnalyticsEvent.Operation.Logout,
            isRetry = isRetry,
            beforeMutation = { operationContext ->
                stopPlaybackForServer(serverId, operationContext)
            },
        ) {
            logout(serverId)
        }
    }

    private fun onRemoveClick(serverId: String, serverType: ServerType, isRetry: Boolean = false, removeAnyway: Boolean = false) {
        runMutation(
            serverId = serverId,
            serverType = serverType,
            operation = ServerManagementAnalyticsEvent.Operation.Remove,
            isRetry = isRetry,
            // Removing a server signs out of it too, so its audio stops the same way (QA-BUG-0049).
            beforeMutation = { operationContext ->
                stopPlaybackForServer(serverId, operationContext)
            },
        ) {
            // The dialog says downloads stay: they become library books while the server is still
            // signed in. Books that could not be kept are named first; the person decides (QA-BUG-0187).
            val notKept = try {
                keepServerDownloads.keep(serverId) { done, total -> updateState { it.copy(keepProgress = KeepProgress(done, total)) } }
            } finally {
                updateState { it.copy(keepProgress = null) }
            }
            if (notKept.isNotEmpty() && !removeAnyway) {
                updateState { it.copy(notKeptDownloads = NotKeptDownloads(serverId, serverType, notKept)) }
                return@runMutation
            }
            updateState { it.copy(notKeptDownloads = null) }
            // "Remove anyway": the downloads that could not be kept go, as the question said.
            // Files that would not delete do not stop it; the person is told once afterwards.
            val allDeleted = notKept.isEmpty() || keepServerDownloads.deleteNotKept(serverId)
            // Its copies stop too, as on sign-out.
            logout(serverId)
            serverRegistry.removeServer(serverId)
            if (!allDeleted) updateState { it.copy(downloadsNotDeleted = true) }
        }
    }

    private fun runMutation(
        serverId: String,
        serverType: ServerType,
        operation: ServerManagementAnalyticsEvent.Operation,
        isRetry: Boolean,
        beforeMutation: suspend (DiagnosticContext) -> Unit = {},
        mutate: suspend () -> Unit,
    ) {
        if (operationInProgress) return
        operationInProgress = true
        updateState { it.copy(isOperationInProgress = true, operationFailure = null) }

        viewModelScope.launch {
            try {
                val succeeded = runServerManagementOperation(
                    analytics = analytics,
                    operation = operation,
                    serverType = serverType,
                    isRetry = isRetry,
                    beforeMutation = beforeMutation,
                    mutate = mutate,
                )
                if (!succeeded) {
                    updateState {
                        it.copy(
                            operationFailure = ServerManagementOperationFailure(
                                serverId = serverId,
                                serverType = serverType,
                                operation = operation,
                            ),
                        )
                    }
                }
            } finally {
                operationInProgress = false
                updateState { it.copy(isOperationInProgress = false) }
            }
        }
    }

    private fun updateServerConfig(
        serverId: String,
        transform: suspend (ServerConfig) -> ServerConfig?,
    ) {
        viewModelScope.launch {
            try {
                val config = serverRegistry.getServer(serverId) ?: return@launch
                serverRegistry.updateServer(transform(config) ?: return@launch)
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (duplicate: DuplicateServerException) {
                updateState { it.copy(alreadyAddedServerId = duplicate.existingServerId) }
            } catch (error: Exception) {
                analytics.logException(
                    error,
                    DiagnosticContext(
                        screen = "server_management",
                        action = "update_server_config",
                        operation = "update_server_config",
                        stage = "terminal",
                        outcome = "failed",
                    ),
                )
            }
        }
    }

    private fun retryFailedOperation() {
        val failure = currentViewState().operationFailure ?: return
        when (failure.operation) {
            ServerManagementAnalyticsEvent.Operation.Logout ->
                onLogoutClick(failure.serverId, failure.serverType, isRetry = true)

            ServerManagementAnalyticsEvent.Operation.Remove ->
                onRemoveClick(failure.serverId, failure.serverType, isRetry = true)
        }
    }

    private fun dismissOperationFailure() {
        updateState { it.copy(operationFailure = null) }
    }
}

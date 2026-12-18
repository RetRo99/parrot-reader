package com.retro99.cloud.implementation

import com.retro99.cloud.implementation.di.platformCloudHttpEngine
import com.retro99.database.api.library.LibraryBookRedirects
import com.retro99.user.api.UserRegistry
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.auth.Auth
import io.github.jan.supabase.auth.FlowType
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.auth.status.SessionStatus
import io.github.jan.supabase.auth.user.UserSession
import io.github.jan.supabase.annotations.SupabaseInternal
import io.github.jan.supabase.createSupabaseClient
import io.github.jan.supabase.functions.Functions
import io.github.jan.supabase.postgrest.Postgrest
import io.github.jan.supabase.storage.Storage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

private data class ActiveClientState(
    val client: SupabaseClient? = null,
    val sessionManager: ProfileSessionManager? = null,
    val profileId: String? = null,
    val initialized: Boolean = false,
)

private data class ObservedSessionStatus(
    val profileId: String,
    val client: SupabaseClient,
    val status: SessionStatus,
)

@Single
class SupabaseClientProvider(
    @Provided private val configuration: CloudConfiguration,
    @Provided private val cloudSessionManager: CloudSessionManager,
    @Provided private val userRegistry: UserRegistry,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val profileMutex = Mutex()
    private val clientState = MutableStateFlow(ActiveClientState())

    init {
        userRegistry.observeActiveProfile()
            .onEach { profile ->
                clientForProfile(profile?.id ?: UserRegistry.DEFAULT_USER_ID)
            }
            .launchIn(scope)
    }

    val isConfigured: Boolean
        get() = configuration.isConfigured

    val redirectUrl: String
        get() = configuration.redirectUrl

    val passwordResetUrl: String
        get() = configuration.passwordResetUrl

    val client: SupabaseClient
        get() {
            val currentState = clientState.value
            check(currentState.profileId == currentProfileId()) {
                "Cloud client does not belong to the active profile"
            }
            return currentState.client ?: error("Cloud client was not initialized")
        }

    fun currentSessionState(): CloudSessionState {
        if (!isConfigured) return CloudSessionState(SessionStatus.NotAuthenticated())
        val state = clientState.value
        val localProfileId = currentProfileId()
        if (state.profileId != localProfileId || state.client == null) {
            return CloudSessionState(SessionStatus.Initializing)
        }
        return sessionState(localProfileId, state.client, state.client.auth.sessionStatus.value)
    }

    @OptIn(SupabaseInternal::class)
    private fun createClient(localProfileId: String): ActiveClientState {
        require(configuration.isConfigured) {
            "Cloud account is not configured"
        }
        val profileSessionManager = cloudSessionManager.forProfile(localProfileId)
        lateinit var created: SupabaseClient
        val client = createSupabaseClient(
            supabaseUrl = configuration.supabaseUrl,
            supabaseKey = configuration.publishableKey,
        ) {
            httpEngine = platformCloudHttpEngine()
            httpConfig {
                install(userSessionGuard(configuration.publishableKey) { created.auth.sessionStatus })
            }
            install(Postgrest)
            install(Storage)
            install(Functions)
            install(Auth) {
                flowType = FlowType.PKCE
                scheme = configuration.redirectScheme
                host = configuration.redirectHost
                defaultRedirectUrl = configuration.redirectUrl
                autoLoadFromStorage = false
                // On Android supabase-kt sets the status to Initializing whenever the app goes to
                // the background, so background sync and prepare workers had no token to send.
                enableLifecycleCallbacks = false
                this.sessionManager = profileSessionManager
            }
        }.also { created = it }
        return ActiveClientState(
            client = client,
            sessionManager = profileSessionManager,
            profileId = localProfileId,
        )
    }

    @OptIn(SupabaseInternal::class)
    private suspend fun switchProfileLocked(localProfileId: String) {
        if (!configuration.isConfigured) {
            clientState.value = ActiveClientState(
                profileId = localProfileId,
                initialized = true,
            )
            return
        }

        val currentState = clientState.value
        val profileAlreadyInitialized = currentState.profileId == localProfileId &&
            currentState.client != null &&
            currentState.initialized
        if (profileAlreadyInitialized) return

        val previousClient = currentState.let { state ->
            if (state.profileId == localProfileId) null else state.client
        }
        if (previousClient != null) {
            // Once unpublished, the outgoing client must be retired even if an observer is cancelled.
            withContext(NonCancellable) {
                clientState.value = ActiveClientState(profileId = localProfileId)
                previousClient.auth.stopAutoRefreshForCurrentSession()
                previousClient.auth.setSessionStatus(SessionStatus.NotAuthenticated())
                currentState.sessionManager?.invalidate()
                previousClient.auth.close()
            }
            currentCoroutineContext().ensureActive()
        }

        val profileClientState = clientState.value.let { state ->
            if (state.profileId == localProfileId &&
                state.client != null &&
                state.sessionManager != null
            ) {
                state.copy(initialized = false)
            } else {
                createClient(localProfileId)
            }
        }
        clientState.value = profileClientState
        val profileClient = profileClientState.client ?: error("Cloud client was not created")
        val restoredSession = profileClient.auth.sessionManager.loadSessionOrNull()
        profileClient.auth.restoreCloudSession(restoredSession)
        val initializedState = clientState.value
        if (initializedState.client === profileClient && initializedState.profileId == localProfileId) {
            clientState.value = initializedState.copy(initialized = true)
        }
    }

    @OptIn(SupabaseInternal::class)
    suspend fun replaceCurrentProfileSession(
        localProfileId: String,
        session: UserSession?,
    ) {
        val currentState = clientState.value
        val currentClient = currentState.client
            ?: error("Cloud client was not created")
        val currentSessionManager = currentState.sessionManager
            ?: error("Cloud session manager was not created")
        check(currentState.profileId == localProfileId) {
            "Cloud authentication started for an inactive profile"
        }

        // The one place a session ends (sign out, forced sign-out, pending cleanup, deletion): redirects belong to it.
        if (session == null) LibraryBookRedirects.endAccountSession(localProfileId)
        currentSessionManager.invalidate(clearStoredSession = true)
        currentClient.auth.clearSession()
        currentClient.auth.close()

        val replacementState = createClient(localProfileId)
        clientState.value = replacementState
        val replacementClient = replacementState.client ?: error("Cloud client was not created")
        replacementClient.auth.restoreCloudSession(session)
        clientState.value = replacementState.copy(initialized = true)
    }

    suspend fun invalidateCurrentProfileCredentials(localProfileId: String) {
        val state = clientState.value
        check(state.profileId == localProfileId) {
            "Cloud sign-out started for an inactive profile"
        }
        state.sessionManager?.invalidate(clearStoredSession = true)
    }

    suspend fun restoreSession(localProfileId: String): CloudSessionState {
        if (!isConfigured) return CloudSessionState(SessionStatus.NotAuthenticated())
        check(currentProfileId() == localProfileId) {
            "Cloud session restored for an inactive profile"
        }
        while (true) {
            val restoreState = clientState.value
            val restoreClient = restoreState.client
                ?.takeIf { restoreState.profileId == localProfileId }
                ?: withProfileSession(localProfileId) { client }
            val auth = restoreClient.auth
            auth.awaitInitialization()
            val restored = sessionState(localProfileId, restoreClient, auth.sessionStatus.value)
            check(currentProfileId() == localProfileId) {
                "Cloud session restored for an inactive profile"
            }
            if (restored.status != SessionStatus.Initializing) return restored
        }
    }

    @OptIn(SupabaseInternal::class)
    suspend fun <T> withProfileSession(
        localProfileId: String,
        operation: suspend () -> T,
    ): T = profileMutex.withLock {
        val currentProfileId = userRegistry.getActiveProfileIdOrDefault()
        check(currentProfileId == localProfileId) {
            "Cloud authentication started for an inactive profile"
        }
        switchProfileLocked(localProfileId)
        check(userRegistry.getActiveProfileIdOrDefault() == localProfileId) {
            "Cloud authentication started for an inactive profile"
        }
        operation()
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    fun observeActiveSessionState(): Flow<CloudSessionState> {
        return userRegistry.observeActiveProfile()
            .map { profile -> profile?.id ?: UserRegistry.DEFAULT_USER_ID }
            .distinctUntilChanged()
            .flatMapLatest { localProfileId ->
                flow<ObservedSessionStatus?> {
                    emit(null)
                    clientForProfile(localProfileId) ?: return@flow
                    emitAll(
                        clientState
                            .map { state ->
                                state.client.takeIf { state.profileId == localProfileId }
                            }
                            .distinctUntilChanged()
                            .flatMapLatest { client ->
                                if (client == null) flowOf(null)
                                else client.auth.sessionStatus.map { status -> ObservedSessionStatus(localProfileId, client, status) }
                            },
                    )
                }
            }
            .map { observed ->
                observed?.let { sessionState(it.profileId, it.client, it.status) }
                    ?: CloudSessionState(SessionStatus.Initializing)
            }
    }

    private suspend fun clientForProfile(localProfileId: String): SupabaseClient? {
        return profileMutex.withLock {
            if (userRegistry.getActiveProfileIdOrDefault() != localProfileId) {
                return@withLock null
            }
            switchProfileLocked(localProfileId)
            clientState.value.takeIf { state -> state.profileId == localProfileId }?.client
        }
    }

    fun currentProfileId(): String {
        return userRegistry.getActiveProfileIdOrDefault()
    }

    private fun sessionState(localProfileId: String, client: SupabaseClient, status: SessionStatus): CloudSessionState {
        if (localProfileId != currentProfileId() || clientState.value.client !== client) {
            return CloudSessionState(SessionStatus.Initializing)
        }
        val accountId = when (status) {
            is SessionStatus.NotAuthenticated ->
                cloudSessionManager.reauthenticationAccountId(localProfileId)
            else -> cloudSessionManager.storedCloudAccountId(localProfileId)
        }
        return CloudSessionState(status, accountId)
    }
}

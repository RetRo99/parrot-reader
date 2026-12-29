package com.retro99.cloud.implementation

import co.touchlab.kermit.Logger
import com.retro99.cloud.implementation.di.platformCloudHttpEngine
import com.retro99.database.api.library.LibraryBookRedirects
import com.retro99.user.api.UserRegistry
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.SupabaseLoggingProcessorFactory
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
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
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
    /**
     * The client's start-up (supabase-kt's own, then the session restore), a coroutine of the provider's scope: no caller's
     * cancellation can leave it half done, and no lock is held while it runs. Set while the client is published and not
     * ready; QA-BUG-3467, 3468, 3470.
     */
    val startUp: Deferred<Unit>? = null,
) {
    /**
     * The client of [localProfileId], once its stored session is loaded into it. A switch publishes the
     * client first, and the client's own start-up then reports NotAuthenticated, which reads as "signed
     * out" when it only means "not loaded yet". QA-BUG-3411.
     */
    fun readyClient(localProfileId: String): SupabaseClient? =
        client?.takeIf { profileId == localProfileId && initialized }
}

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
    /** Where each client's Auth plugin logs; a test passes one that parks supabase-kt's own start-up. */
    private val authLoggingFactory: SupabaseLoggingProcessorFactory? = null,
) {
    private val log = Logger.withTag("SupabaseClientProvider")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val profileMutex = Mutex()

    /**
     * Held for every change of [clientState]: a profile switch and a session replacement. A leaf lock: whoever holds it
     * never waits for [profileMutex], because a replacement is run both by callers that hold [profileMutex] (which is not
     * reentrant) and by lock-free ones (a server's sign-out). Without it a restore that found the replacement's client not
     * ready switched onto that client, loaded the session stored before the replacement and wrote it over the replaced one.
     */
    private val clientChange = Mutex()
    private val clientState = MutableStateFlow(ActiveClientState())

    init {
        scope.launch {
            // collectLatest: a client whose start-up hangs must not keep the next profile's switch waiting (QA-BUG-3468).
            userRegistry.observeActiveProfile().collectLatest { profile ->
                readyClientFor(profile?.id ?: UserRegistry.DEFAULT_USER_ID)
            }
        }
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

    /**
     * The active profile's session state. A client that is not ready is finished first, as [observeActiveSessionState],
     * [withProfileSession] and [restoreSession] do (QA-BUG-3465), so a client that a cancelled switch left behind is never
     * reported as Initializing for good (QA-BUG-3470). Waits, cancellably and holding no lock, while a start-up runs.
     * Initializing only when the profile stopped being the active one meanwhile.
     */
    suspend fun currentSessionState(): CloudSessionState {
        if (!isConfigured) return CloudSessionState(SessionStatus.NotAuthenticated())
        val localProfileId = currentProfileId()
        val client = readyClientFor(localProfileId)
            ?: return CloudSessionState(SessionStatus.Initializing)
        return sessionState(localProfileId, client, client.auth.sessionStatus.value)
    }

    /** The stored account of the active profile; a preferences read, never waits for a client start-up. */
    fun storedAccountId(): String? =
        if (isConfigured) cloudSessionManager.storedCloudAccountId(currentProfileId()) else null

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
                loggingFactory = authLoggingFactory
            }
        }.also { created = it }
        return ActiveClientState(
            client = client,
            sessionManager = profileSessionManager,
            profileId = localProfileId,
        )
    }

    /**
     * supabase-kt's own start-up checks that a fresh client is still Initializing and, a moment later, writes
     * NotAuthenticated from its own thread. A restore that lands before that write is overwritten by it, and the
     * stored session is lost (QA-BUG-3411), so the start-up finishes first.
     */
    private suspend fun Auth.restoreAfterStartUp(session: UserSession?) {
        awaitInitialization()
        restoreCloudSession(session)
    }

    /**
     * Starts [state]'s client in the provider's scope: supabase-kt's own start-up, then [session] (QA-BUG-3411). Holds no
     * lock while it runs; once done it marks the client ready, unless the client was retired meanwhile.
     */
    private fun launchStartUp(state: ActiveClientState, session: UserSession?): Deferred<Unit> {
        val client = state.client ?: error("Cloud client was not created")
        return scope.async {
            client.auth.restoreAfterStartUp(session)
            clientChange.withLock {
                val current = clientState.value
                if (current.client === client) {
                    clientState.value = current.copy(initialized = true, startUp = null)
                    log.d { "client initialized, session restored: ${session != null}" }
                }
            }
        }
    }

    /**
     * Holding [clientChange]: the start-up of the published client that is not ready, the running one or, when it failed
     * or was never launched (a switch cancelled right after publishing), a new one over the stored session.
     */
    private suspend fun startUpLocked(state: ActiveClientState): Deferred<Unit> {
        state.startUp?.takeUnless { it.isCompleted }?.let { return it }
        val restoredSession = state.client?.auth?.sessionManager?.loadSessionOrNull()
        val startUp = launchStartUp(state, restoredSession)
        clientState.value = state.copy(initialized = false, startUp = startUp)
        return startUp
    }

    /** A retired client's start-up is cancelled, not joined: its tail takes [clientChange], which the retirer holds. */
    private fun ActiveClientState.cancelStartUp() = startUp?.cancel()

    /**
     * Waits for [startUp] holding no lock. A cancelled caller only stops waiting; a start-up cancelled because its client
     * was retired returns, and the caller looks at the state again.
     */
    private suspend fun awaitStartUp(startUp: Deferred<Unit>) {
        try {
            startUp.await()
        } catch (cancelled: CancellationException) {
            currentCoroutineContext().ensureActive()
        }
    }

    /** Holding [profileMutex]: publishes the client of [localProfileId] and returns its start-up, null when it is ready. */
    @OptIn(SupabaseInternal::class)
    private suspend fun switchProfileLocked(localProfileId: String): Deferred<Unit>? = clientChange.withLock {
        if (!configuration.isConfigured) {
            clientState.value = ActiveClientState(
                profileId = localProfileId,
                initialized = true,
            )
            return@withLock null
        }

        val currentState = clientState.value
        val profileAlreadyInitialized = currentState.profileId == localProfileId &&
            currentState.client != null &&
            currentState.initialized
        if (profileAlreadyInitialized) return@withLock null

        val previousClient = currentState.let { state ->
            if (state.profileId == localProfileId) null else state.client
        }
        if (previousClient != null) {
            log.d { "profile switch: retiring the client of the previous profile" }
            // Once unpublished, the outgoing client must be retired even if an observer is cancelled.
            withContext(NonCancellable) {
                clientState.value = ActiveClientState(profileId = localProfileId)
                currentState.cancelStartUp()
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
                log.d { "profile switch: reusing the published client" }
                state.copy(initialized = false)
            } else {
                log.d { "profile switch: created a client" }
                createClient(localProfileId)
            }
        }
        clientState.value = profileClientState
        startUpLocked(profileClientState)
    }

    /**
     * The client of [localProfileId] once it is ready, finishing a start-up that a cancelled switch or replacement left
     * behind (QA-BUG-3465) and waiting for one that runs, holding no lock. Null when the profile is not the active one
     * or the cloud is not configured. Serves [observeActiveSessionState], [restoreSession] and [currentSessionState].
     * Only a switch of profile takes [profileMutex]; finishing the published client takes only [clientChange], so it
     * can be asked for from inside a [withProfileSession] operation.
     */
    private suspend fun readyClientFor(localProfileId: String): SupabaseClient? {
        while (true) {
            clientState.value.readyClient(localProfileId)?.let { return it }
            val startUp = clientChange.withLock {
                clientState.value
                    .takeIf { it.profileId == localProfileId && it.client != null && !it.initialized }
                    ?.let { startUpLocked(it) }
            } ?: run {
                // An operation of withProfileSession already holds profileMutex, which is not reentrant: taking it would
                // wait for itself. Its profile is pinned, so another profile's client is not ready for it.
                if (currentCoroutineContext()[ProfileSessionHeld.Key] != null) return null
                profileMutex.withLock {
                    if (userRegistry.getActiveProfileIdOrDefault() != localProfileId) return null
                    switchProfileLocked(localProfileId)
                }
            }
            if (!configuration.isConfigured) return null
            startUp?.let { awaitStartUp(it) }
        }
    }

    /**
     * Replaces the profile's client and session. The whole change, from retiring the old client to publishing the new one,
     * cannot be cancelled: a caller cancelled half-way (the rollback after ProfileAlreadyLinked) used to lose the session
     * it was restoring (QA-BUG-3467). Only the wait for the new client's start-up is cancellable.
     */
    @OptIn(SupabaseInternal::class)
    suspend fun replaceCurrentProfileSession(
        localProfileId: String,
        session: UserSession?,
    ) {
        val startUp = withContext(NonCancellable) {
            clientChange.withLock {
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
                // The old client is signed out below: no reader may take it for the profile's state while the replacement starts.
                clientState.value = currentState.copy(initialized = false)
                currentState.cancelStartUp()
                currentSessionManager.invalidate(clearStoredSession = true)
                currentClient.auth.clearSession()
                currentClient.auth.close()

                val replacementState = createClient(localProfileId)
                val startUp = launchStartUp(replacementState, session)
                clientState.value = replacementState.copy(startUp = startUp)
                startUp
            }
        }
        awaitStartUp(startUp)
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
            // A client whose switch or replacement has not finished starting is not trusted; wait for it, holding no lock.
            val restoreClient = readyClientFor(localProfileId)
                ?: error("Cloud session restored for an inactive profile")
            val auth = restoreClient.auth
            auth.awaitInitialization()
            val restored = sessionState(localProfileId, restoreClient, auth.sessionStatus.value)
            check(currentProfileId() == localProfileId) {
                "Cloud session restored for an inactive profile"
            }
            log.d { "restoreSession: ${restored.status::class.simpleName}" }
            if (restored.status != SessionStatus.Initializing) return restored
        }
    }

    private class Done<T>(val value: T)

    /** Marks the coroutines running inside [withProfileSession], which hold [profileMutex]. */
    private object ProfileSessionHeld : AbstractCoroutineContextElement(Key) {
        object Key : CoroutineContext.Key<ProfileSessionHeld>
    }

    /**
     * Runs [operation] with the active profile's client ready, holding [profileMutex] but no [clientChange] and, while the
     * client starts, not even [profileMutex], so a start-up that never ends blocks nothing else (QA-BUG-3468).
     */
    suspend fun <T> withProfileSession(
        localProfileId: String,
        operation: suspend () -> T,
    ): T {
        while (true) {
            val startUp = profileMutex.withLock {
                check(userRegistry.getActiveProfileIdOrDefault() == localProfileId) {
                    "Cloud authentication started for an inactive profile"
                }
                switchProfileLocked(localProfileId)
            }
            startUp?.let { awaitStartUp(it) }
            val done = profileMutex.withLock {
                check(userRegistry.getActiveProfileIdOrDefault() == localProfileId) {
                    "Cloud authentication started for an inactive profile"
                }
                // A replacement that began meanwhile has published a client that is not ready: look again.
                val state = clientState.value
                if (state.profileId == localProfileId && state.initialized) Done(withContext(ProfileSessionHeld) { operation() }) else null
            }
            if (done != null) return done.value
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    fun observeActiveSessionState(): Flow<CloudSessionState> {
        return userRegistry.observeActiveProfile()
            .map { profile -> profile?.id ?: UserRegistry.DEFAULT_USER_ID }
            .distinctUntilChanged()
            .flatMapLatest { localProfileId ->
                flow<ObservedSessionStatus?> {
                    emit(null)
                    readyClientFor(localProfileId) ?: return@flow
                    emitAll(
                        clientState
                            .map { state -> state.readyClient(localProfileId) }
                            .distinctUntilChanged()
                            .flatMapLatest { client ->
                                if (client == null) {
                                    // A switch or replacement cancelled while its client started leaves that client
                                    // unready for good: finish the start-up here, as the lock-holders do (QA-BUG-3465).
                                    flow<ObservedSessionStatus?> {
                                        emit(null)
                                        readyClientFor(localProfileId)
                                    }
                                } else {
                                    client.auth.sessionStatus.map { status -> ObservedSessionStatus(localProfileId, client, status) }
                                }
                            },
                    )
                }
            }
            .map { observed ->
                observed?.let { sessionState(it.profileId, it.client, it.status) }
                    ?: CloudSessionState(SessionStatus.Initializing)
            }
    }

    fun currentProfileId(): String {
        return userRegistry.getActiveProfileIdOrDefault()
    }

    private fun sessionState(localProfileId: String, client: SupabaseClient, status: SessionStatus): CloudSessionState {
        if (localProfileId != currentProfileId() || clientState.value.readyClient(localProfileId) !== client) {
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

package com.retro99.server.implementation

import com.retro99.base.server.ServerAddress
import co.touchlab.kermit.Logger
import com.retro99.preferences.api.Preferences
import com.retro99.preferences.api.PreferencesKey
import com.retro99.preferences.api.getObject
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import com.retro99.preferences.api.putObject
import com.retro99.server.api.ServerAuthState
import com.retro99.server.api.ServerAuthStateProvider
import com.retro99.server.api.PublicCatalogueSources
import com.retro99.server.api.ServerConfig
import com.retro99.server.api.ServerCredentials
import com.retro99.server.api.ServerRegistry
import com.retro99.server.api.SourceDefinition
import com.retro99.server.api.ServerType
import com.retro99.base.server.isCatalogue
import com.retro99.server.api.OpdsCredentialStore
import com.retro99.server.api.OpdsAccountDetails
import com.retro99.server.api.CatalogueAccountEditor
import com.retro99.server.api.CatalogueAccessStore
import com.retro99.server.api.CatalogueWorkController
import com.retro99.server.api.DuplicateServerException
import com.retro99.user.api.UserRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.Clock
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

@Single(binds = [ServerRegistry::class, CatalogueAccountEditor::class])
class ServerRegistryImpl(
    private val preferences: Preferences,
    @Provided private val userRegistry: UserRegistry,
    @Provided private val authStateProviders: List<ServerAuthStateProvider>,
    // No default values on these: the generated Koin module leaves a parameter that has one
    // alone, and the registry would then clear stores and cancel work nobody else uses.
    @Provided private val opdsCredentials: OpdsCredentialStore,
    @Provided private val catalogueAccess: CatalogueAccessStore,
    @Provided private val catalogueWork: List<CatalogueWorkController>,
) : ServerRegistry, CatalogueAccountEditor {

    private val logger = Logger.withTag("ServerRegistry")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /**
     * Guards the lists in memory and their saved copies. Held for short, local steps only, and never while waiting for the profile's
     * database session: a sync pass holds that session for its whole length and may read the registry from inside it
     * (ServerTokenProviderImpl.refreshToken, on a request of the Storyteller pass whose saved token has run out), so a wait the
     * other way round leaves both waiting for good (QA-BUG-0617).
     */
    private val mutex = Mutex()

    /**
     * One change of a catalogue at a time, around its catalogue work (saved pages, the download queue), which waits for the database
     * session. The lock order: [catalogueChanges], then the database session, then [mutex]. So removing, moving or switching off a
     * catalogue, adding one, saving or clearing its account details and clearing credentials must not be called from inside the session;
     * reading the registry, and updating a server that is no catalogue, may be.
     */
    private val catalogueChanges = Mutex()

    /**
     * [work] (cancel or forget) outside [mutex], then [change] inside it, then [work] again: the first as it always ran, before the
     * change is published (a change that then fails leaves nothing fetched behind); the second for what began in between, which
     * [mutex] used to keep from starting. Null [profileId]: the change touches no catalogue work.
     */
    private suspend fun changeCatalogue(profileId: String?, work: suspend (String) -> Unit, change: suspend () -> Unit) {
        if (profileId != null) work(profileId)
        mutex.withLock { change() }
        if (profileId != null) work(profileId)
    }

    // In-memory cache backed by preferences (scoped to active user)
    private val _servers = MutableStateFlow<Map<String, ServerConfig>>(emptyMap())
    private val _credentials = MutableStateFlow<Map<String, ServerCredentials>>(emptyMap())

    // Entries of a type this build does not know (QA-BUG-0160), kept as read and written back on every save.
    private var unknownServerEntries: List<JsonElement> = emptyList()
    private var unknownCatalogueEntries: List<JsonElement> = emptyList()

    // Track current user to detect switches
    private var currentUserId: String? = null

    init {
        // Load data for initial active user
        loadForActiveUser()

        // React to user profile changes
        // Use getActiveProfileId() directly to avoid null emission when profile not yet in map
        userRegistry.observeActiveProfile()
            .map { it?.id }
            .distinctUntilChanged()
            .onEach { userId ->
                reloadForUserIfChanged(userId)
            }
            .launchIn(scope)
    }

    private fun loadForActiveUser() {
        // Called during init - no other coroutines running yet, safe without mutex
        val userId = userRegistry.getActiveProfileId()
        reloadForUserInternal(userId)
    }

    private suspend fun reloadForUserIfChanged(userId: String?) = mutex.withLock {
        if (userId != currentUserId) {
            reloadForUserInternal(userId)
        }
    }

    /**
     * Internal reload - must be called either:
     * 1. During init (no concurrency)
     * 2. While holding the mutex
     */
    private fun reloadForUserInternal(userId: String?) {
        currentUserId = userId

        if (userId == null) {
            // No active user, clear state
            _servers.value = emptyMap()
            _credentials.value = emptyMap()
            return
        }

        loadFromPreferences(userId)
    }

    private fun loadFromPreferences(userId: String) {
        // Load servers for this user
        val serversKey = PreferencesKey.UserScoped(userId, PreferencesKey.RegisteredServers.name)
        val catalogueKey = PreferencesKey.UserScoped(userId, PreferencesKey.CatalogueSources.name)
        val (registered, unknown) = decodeServerList(preferences.getStringOrNull(serversKey), logger)
        unknownServerEntries = unknown
        val (catalogue, unknownCatalogue) = decodeServerList(preferences.getStringOrNull(catalogueKey), logger)
        unknownCatalogueEntries = unknownCatalogue
        val servers = registered.filter { !it.type.isCatalogue } + catalogue.filter { it.type.isCatalogue }
        _servers.value = servers.associateBy { it.id }

        // Load credentials for this user
        val credentialsKey = PreferencesKey.UserScoped(userId, PreferencesKey.ServerCredentials.name)
        val credentials = preferences.getObject<List<ServerCredentials>>(credentialsKey)
        if (credentials != null) {
            _credentials.value = credentials.filter { _servers.value[it.serverId]?.type?.isCatalogue != true }.associateBy { it.serverId }
        } else {
            _credentials.value = emptyMap()
        }
    }

    // ==================== Server Management ====================

    override fun observeAllServers(): Flow<List<ServerConfig>> {
        return _servers.map { it.values.toList().sortedBy { server -> server.name } }
    }

    override suspend fun getAllServers(): List<ServerConfig> = mutex.withLock {
        ensureCurrentUser()
        _servers.value.values.toList()
    }

    @OptIn(ExperimentalUuidApi::class)
    override suspend fun addServer(
        name: String,
        type: ServerType,
        baseUrl: String,
        instanceIds: List<String>,
    ): ServerConfig = checkNotNull(add(Uuid.random().toString(), name, type, baseUrl, instanceIds))

    @OptIn(ExperimentalUuidApi::class)
    override suspend fun addServerIf(
        definition: SourceDefinition,
        type: ServerType,
        canApply: (Collection<ServerConfig>) -> Boolean,
    ): ServerConfig? = add(
        Uuid.random().toString(), definition.name, type, definition.url, definition.instanceIds, canApply, definition,
    )

    override suspend fun savePublicCatalogue(source: ServerConfig, canApply: () -> Boolean) {
        require(PublicCatalogueSources.find(source.id) == source)
        val profile = userRegistry.getActiveProfileId() ?: return
        catalogueChanges.withLock {
            mutex.withLock {
                ensureCurrentUser()
                if (currentUserId != profile || !canApply() || PublicCatalogueSources.savedFor(source, _servers.value.values) != null) return
                addLocked(source.id, source.name, source.type, source.baseUrl, emptyList(), null, source)
            }
        }
    }

    override suspend fun addServerWithId(
        id: String,
        name: String,
        type: ServerType,
        baseUrl: String,
    ): ServerConfig = checkNotNull(add(id, name, type, baseUrl, emptyList()))

    private suspend fun add(
        id: String,
        name: String,
        type: ServerType,
        baseUrl: String,
        instanceIds: List<String>,
        canApply: ((Collection<ServerConfig>) -> Boolean)? = null,
        definition: SourceDefinition? = null,
    ): ServerConfig? {
        val profile = userRegistry.getActiveProfileId()
        val store = suspend {
            mutex.withLock {
                ensureCurrentUser()
                if (canApply != null && (currentUserId != profile || !canApply(_servers.value.values))) return@withLock null
                addLocked(id, name, type, baseUrl, instanceIds, definition)
            }
        }
        // A sibling must not appear after a checked catalogue change starts cancelling or forgetting work.
        return if (type.isCatalogue) catalogueChanges.withLock { store() } else store()
    }

    private suspend fun addLocked(
        id: String,
        name: String,
        type: ServerType,
        baseUrl: String,
        instanceIds: List<String>,
        definition: SourceDefinition?,
        preset: ServerConfig? = null,
    ): ServerConfig {
        val previousType = _servers.value[id]?.type
        // Only a new library entry is refused; an existing id (Parrot Cloud, Local, restore)
        // is overwritten as before. Catalogue sources keep their own exact-address check.
        if (previousType == null && !type.isCatalogue) {
            sameServerAs(id, type, baseUrl, instanceIds)?.let { throw DuplicateServerException(it.id) }
        }
        check(!type.isCatalogue || previousType == null) { "Catalogue source id already exists" }
        check(previousType == null || previousType.isCatalogue == type.isCatalogue) {
            "Cannot change between library server and catalogue source"
        }
        val config = ServerConfig(
            id = id,
            name = name,
            type = type,
            baseUrl = if (type.isCatalogue) baseUrl else baseUrl.trimEnd('/'),
            addedAt = Clock.System.now().toEpochMilliseconds(),
            instanceIds = instanceIds,
        ).let { preset?.copy(addedAt = it.addedAt) ?: definition?.initialConfig(it) ?: it }

        val previousServers = _servers.value
        persistStateMutation(
            previousValue = previousServers,
            updatedValue = previousServers + (config.id to config),
            update = { _servers.value = it },
            persist = { persistServersFor(type) },
        )

        return config
    }

    override suspend fun updateServer(config: ServerConfig) {
        if (!config.type.isCatalogue) return mutex.withLock { update(config) }
        catalogueChanges.withLock {
            // Fail closed before publishing a retargeted address (or a switched-off catalogue): its work is stopped first.
            val stopFor = mutex.withLock {
                ensureCurrentUser()
                val previous = _servers.value[config.id]
                currentUserId.takeIf { previous?.type?.isCatalogue == true && (previous.baseUrl != config.baseUrl || previous.enabled && !config.enabled) }
            }
            changeCatalogue(stopFor, { cancelCatalogueWork(it, config.id) }) { update(config) }
        }
    }

    override suspend fun updateServerIf(
        expected: ServerConfig,
        config: ServerConfig,
        canApply: (Collection<ServerConfig>) -> Boolean,
    ): Boolean {
        if (!config.type.isCatalogue) return mutex.withLock {
            ensureCurrentUser()
            matches(expected, canApply).also { if (it) update(config) }
        }
        return catalogueChanges.withLock {
            val profile = mutex.withLock {
                ensureCurrentUser()
                if (!matches(expected, canApply)) return@withLock null
                currentUserId
            } ?: return@withLock false
            val stopFor = profile.takeIf { expected.baseUrl != config.baseUrl || expected.enabled && !config.enabled }
            var applied = false
            changeCatalogue(stopFor, { cancelCatalogueWork(it, config.id) }) {
                ensureCurrentUser()
                if (currentUserId == profile && matches(expected, canApply)) {
                    update(config)
                    applied = true
                }
            }
            applied
        }
    }

    override suspend fun removeServerIf(
        expected: ServerConfig,
        canApply: (Collection<ServerConfig>) -> Boolean,
    ): Boolean = catalogueChanges.withLock {
        val profile = mutex.withLock {
            ensureCurrentUser()
            if (!matches(expected, canApply)) return@withLock null
            currentUserId
        } ?: return@withLock false
        var applied = false
        changeCatalogue(profile.takeIf { expected.type.isCatalogue && !isPublicShortcut(profile, expected) }, { forgetCatalogueWork(it, expected.id) }) {
            ensureCurrentUser()
            if (currentUserId == profile && matches(expected, canApply)) {
                remove(expected.id)
                applied = true
            }
        }
        applied
    }

    /** Called under [mutex] before destructive work and again before publishing a checked change. */
    private fun matches(expected: ServerConfig, canApply: (Collection<ServerConfig>) -> Boolean): Boolean =
        _servers.value[expected.id] == expected && canApply(_servers.value.values)

    /** Inside [mutex]. A catalogue's work was stopped by the caller. */
    private suspend fun update(config: ServerConfig) {
        ensureCurrentUser()
        if (config.type.isCatalogue) {
            val previous = _servers.value[config.id]
            check(previous?.type?.isCatalogue == true) { "Catalogue source must already exist" }
            val profileId = currentUserId ?: error("No active profile")
            // To another scheme, host or port. A change of path or query is the same catalogue server.
            val moved = previous.baseUrl != config.baseUrl && !ServerAddress.sameOrigin(previous.baseUrl, config.baseUrl)
            // Losing optional credentials on a failed config write is safer than sending them elsewhere.
            if (moved) opdsCredentials.remove(profileId, config.id)
            // What a preset said about its own catalogue says nothing about another one. A
            // search address kept across a move would send what the user types to the old host.
            // The custom headers are secrets for the old host: they do not follow the catalogue to another one.
            val stored = if (moved) config.copy(searchTemplate = null, listEntriesAreBooks = false, headers = emptyList(), accountName = null, accountNameRemoved = false) else config
            persistStateMutation(
                previousValue = _servers.value,
                updatedValue = _servers.value + (config.id to stored),
                update = { _servers.value = it },
                persist = ::persistCatalogueSources,
            )
            return
        }
        val previous = _servers.value[config.id]
        check(previous?.type?.isCatalogue != true) { "Cannot change catalogue source type" }
        // A changed address must not land on another entry's; entries already twins stay as they are.
        if (previous != null && !ServerAddress.sameServer(previous.baseUrl, config.baseUrl)) {
            sameServerAs(config.id, config.type, config.baseUrl, emptyList())
                ?.let { throw DuplicateServerException(it.id) }
        }
        // The custom headers are secrets for the old host: they do not follow the server to another one.
        val stored = if (previous != null && !ServerAddress.sameOrigin(previous.baseUrl, config.baseUrl)) config.copy(headers = emptyList()) else config
        persistStateMutation(
            previousValue = _servers.value,
            updatedValue = _servers.value + (config.id to stored),
            update = { _servers.value = it },
            persist = ::persistServers,
        )
    }

    override suspend fun removeServer(serverId: String) = catalogueChanges.withLock {
        val catalogueOf = mutex.withLock {
            ensureCurrentUser()
            val config = _servers.value[serverId]
            currentUserId?.takeIf { config != null && config.type.isCatalogue && !isPublicShortcut(it, config) }
        }
        changeCatalogue(catalogueOf, { forgetCatalogueWork(it, serverId) }) { remove(serverId) }
    }

    /** A public bookmark without custom access can disappear while its underlying public catalogue keeps serving a book. */
    private fun isPublicShortcut(profileId: String, config: ServerConfig): Boolean =
        PublicCatalogueSources.isShortcut(config, hasAccount = opdsCredentials.get(profileId, config.id) != null)

    /** Inside [mutex]. A catalogue's work was forgotten by the caller. */
    private suspend fun remove(serverId: String) {
        ensureCurrentUser()
        val server = _servers.value[serverId]
        if (server?.type?.isCatalogue == true) {
            val profileId = currentUserId ?: error("No active profile")
            persistStateMutation(
                previousValue = _servers.value,
                updatedValue = _servers.value - serverId,
                update = { _servers.value = it },
                persist = ::persistCatalogueSources,
            )
            opdsCredentials.remove(profileId, serverId)
            catalogueAccess.remove(profileId, serverId)
            return
        }
        authStateProviders.firstOrNull { provider -> provider.serverType == server?.type }
            ?.clearAuthentication(server ?: return)
        // Credentials go first: if the server list then fails to save, what is left is a
        // signed-out server, never a removed one whose credentials stay saved (QA-BUG-0043).
        forgetCredentials(serverId)
        persistStateMutation(
            previousValue = _servers.value,
            updatedValue = _servers.value - serverId,
            update = { _servers.value = it },
            persist = ::persistServers,
        )
        forgetReadAloudPlaces(serverId)
    }

    /** Read aloud's places of the server's books (RA-12), as listed when they were saved, go with it. */
    private fun forgetReadAloudPlaces(serverId: String) {
        val userId = currentUserId ?: return
        val booksKey = PreferencesKey.UserScoped(userId, PreferencesKey.ReadAloudSentencePlaceBooks(serverId).name)
        preferences.getObject<List<String>>(booksKey).orEmpty().forEach { bookUuid ->
            preferences.remove(PreferencesKey.UserScoped(userId, PreferencesKey.ReadAloudSentencePlace(serverId, bookUuid).name))
        }
        preferences.remove(booksKey)
    }

    override suspend fun getServer(serverId: String): ServerConfig? = mutex.withLock {
        ensureCurrentUser()
        _servers.value[serverId]
    }

    // ==================== Authentication State ====================

    override fun observeAllAuthStates(): Flow<Map<String, ServerAuthState>> {
        return _servers.flatMapLatest { servers ->
            if (servers.isEmpty()) {
                flowOf(emptyMap())
            } else {
                val states = servers.values.map { server -> observeAuthState(server.id) }
                combine(states) { authStates ->
                    authStates.map { state -> state as ServerAuthState }
                        .associateBy { state -> state.serverId }
                }
            }
        }
    }

    override fun observeAuthState(serverId: String): Flow<ServerAuthState> {
        return _servers.map { servers -> servers[serverId] }
            .flatMapLatest { server ->
                if (server == null || server.type.isCatalogue) {
                    flowOf(ServerAuthState.NotAuthenticated(serverId))
                } else {
                    val provider = authStateProviders.firstOrNull { authProvider ->
                        authProvider.serverType == server.type
                    }
                    provider?.observeAuthState(server)
                        ?: _credentials.flatMapLatest { credentials ->
                            flow {
                                val state = getAuthStateForServer(serverId, credentials[serverId])
                                emit(state)
                                // QA-BUG-1217: flip to "Sign in again" when the clock passes expiresAt.
                                val expiresAt = credentials[serverId]?.expiresAt
                                // With a refresh token the next request renews silently, so the card keeps saying signed in.
                                if (state is ServerAuthState.Authenticated && expiresAt != null && credentials[serverId]?.refreshToken == null) {
                                    delay(expiresAt - Clock.System.now().toEpochMilliseconds() + 1)
                                    emit(ServerAuthState.TokenExpired(serverId, expiresAt))
                                }
                            }
                        }
                }
            }
    }

    override fun observeAuthenticatedServers(): Flow<List<ServerConfig>> {
        return combine(_servers, observeAllAuthStates()) { servers, authStates ->
            servers.values.filter { server ->
                authStates[server.id] is ServerAuthState.Authenticated
            }
        }
    }

    override suspend fun isAuthenticated(serverId: String): Boolean {
        val server = _servers.value[serverId] ?: return false
        if (server.type.isCatalogue) return false
        val provider = authStateProviders.firstOrNull { authProvider ->
            authProvider.serverType == server.type
        }
        return provider?.isAuthenticated(server)
            ?: _credentials.value.containsKey(serverId)
    }

    override suspend fun getAuthenticatedServers(): List<ServerConfig> {
        return _servers.value.values.filter { server -> isAuthenticated(server.id) }
    }

    private fun getAuthStateForServer(
        serverId: String,
        credential: ServerCredentials?
    ): ServerAuthState {
        if (credential == null) {
            return ServerAuthState.NotAuthenticated(serverId)
        }

        val expiresAt = credential.expiresAt
        val now = Clock.System.now().toEpochMilliseconds()
        if (expiresAt != null && expiresAt < now && credential.refreshToken == null) {
            return ServerAuthState.TokenExpired(serverId, expiresAt)
        }

        return ServerAuthState.Authenticated(
            serverId = serverId,
            username = credential.username,
            authenticatedAt = now,
        )
    }

    // ==================== Credentials Management ====================

    override suspend fun saveCredentials(credentials: ServerCredentials) = mutex.withLock {
        ensureCurrentUser()
        val server = _servers.value[credentials.serverId]
        check(server?.type?.isCatalogue != true) { "Catalogue credentials must use OpdsCredentialStore" }
        check(authStateProviders.none { provider -> provider.serverType == server?.type }) {
            "Managed servers do not store ServerCredentials"
        }
        val previousCredentials = _credentials.value
        persistStateMutation(
            previousValue = previousCredentials,
            updatedValue = previousCredentials + (credentials.serverId to credentials),
            update = { _credentials.value = it },
            persist = ::persistCredentials,
        )
    }

    override suspend fun getCredentials(serverId: String): ServerCredentials? {
        if (_servers.value[serverId]?.type?.isCatalogue == true) return null
        return _credentials.value[serverId]
    }

    override suspend fun clearCredentials(serverId: String) = catalogueChanges.withLock {
        val catalogueOf = mutex.withLock {
            ensureCurrentUser()
            signedInCatalogues().firstOrNull { it.second == serverId }?.first
        }
        changeCatalogue(catalogueOf, { forgetCatalogueWork(it, serverId) }) {
            ensureCurrentUser()
            val server = _servers.value[serverId]
            if (server?.type?.isCatalogue == true) {
                if (catalogueOf != null) opdsCredentials.remove(catalogueOf, serverId)
                setAccountName(serverId, null)
                return@changeCatalogue
            }
            val provider = authStateProviders.firstOrNull { authProvider ->
                authProvider.serverType == server?.type
            }
            if (server != null && provider != null) {
                provider.clearAuthentication(server)
            }
            forgetCredentials(serverId)
        }
    }

    /**
     * Inside [mutex]: the profile and id of each catalogue that has account details. One that never had any has nothing private
     * to lose, so signing out of it leaves its downloads and saved pages alone.
     */
    private suspend fun signedInCatalogues(): List<Pair<String, String>> {
        val profileId = currentUserId ?: return emptyList()
        return _servers.value.values.filter { it.type.isCatalogue && opdsCredentials.get(profileId, it.id) != null }.map { profileId to it.id }
    }

    private fun forgetCredentials(serverId: String) = persistStateMutation(
        previousValue = _credentials.value,
        updatedValue = _credentials.value - serverId,
        update = { _credentials.value = it },
        persist = ::persistCredentials,
    )

    /** Inside [mutex]: the account's user name kept on the catalogue, which syncs as a pre-fill (never the password). */
    private fun setAccountName(serverId: String, name: String?) {
        // A null name here is the user's own removal (an account removed, a sign-out) of a hint this phone held: it is what other phones are told to clear.
        val removed = name == null
        val server = _servers.value[serverId]?.takeIf { it.accountName != name || !removed && it.accountNameRemoved } ?: return
        persistStateMutation(
            previousValue = _servers.value,
            updatedValue = _servers.value + (serverId to server.copy(accountName = name, accountNameRemoved = removed)),
            update = { _servers.value = it },
            persist = ::persistCatalogueSources,
        )
    }

    override suspend fun saveAccount(sourceId: String, details: OpdsAccountDetails) = catalogueChanges.withLock {
        val profileId = mutex.withLock {
            ensureCurrentUser()
            check(_servers.value[sourceId]?.type?.isCatalogue == true) { "Account details belong to a catalogue source" }
            (currentUserId ?: error("No active profile")).takeIf { opdsCredentials.get(it, sourceId) != details }
        } ?: return@withLock
        // Stop first: nothing started under the old details may finish under the new ones.
        changeCatalogue(profileId, { cancelCatalogueWork(it, sourceId) }) {
            opdsCredentials.save(profileId, sourceId, details)
            setAccountName(sourceId, details.username)
            // So the Libraries row reads "Signed in as ..." at once, not "no account needed" until the first request (QA-BUG-0635).
            catalogueAccess.recordSuccess(profileId, sourceId, details.username, Clock.System.now().toEpochMilliseconds())
        }
    }

    override suspend fun clearAllCredentials() = catalogueChanges.withLock {
        val catalogues = mutex.withLock {
            ensureCurrentUser()
            signedInCatalogues()
        }
        changeCatalogue(catalogues.firstOrNull()?.first, { catalogues.forEach { (profileId, id) -> forgetCatalogueWork(profileId, id) } }) {
            ensureCurrentUser()
            catalogues.forEach { (profileId, id) -> opdsCredentials.remove(profileId, id) }
            // The synced sign-in name is part of the account: sign out of everything removes it too, and tells the other phones.
            _servers.value.values.filter { it.type.isCatalogue && it.accountName != null }.forEach { setAccountName(it.id, null) }
            _servers.value.values.toList().forEach { server ->
                authStateProviders.firstOrNull { provider -> provider.serverType == server.type }
                    ?.clearAuthentication(server)
            }
            persistStateMutation(
                previousValue = _credentials.value,
                updatedValue = emptyMap(),
                update = { _credentials.value = it },
                persist = ::persistCredentials,
            )
        }
    }

    override suspend fun deactivateServer(serverId: String) {
        val server = getServer(serverId)
        if (server?.type?.isCatalogue == true) {
            updateServer(server.copy(enabled = false))
            return
        }
        clearCredentials(serverId)
    }

    // ==================== Persistence ====================

    private fun ensureCurrentUser() {
        val profileId = userRegistry.getActiveProfileId()
        if (profileId != currentUserId) reloadForUserInternal(profileId)
    }

    private suspend fun cancelCatalogueWork(profileId: String, sourceId: String) {
        catalogueWork.forEach { it.cancel(profileId, sourceId) }
    }

    private suspend fun forgetCatalogueWork(profileId: String, sourceId: String) {
        catalogueWork.forEach { it.forget(profileId, sourceId) }
    }

    /**
     * Another entry of [type] at the same address, or sharing one of [instanceIds]. Dropbox has one
     * address for every account, so there only the account (its instance id) makes a twin.
     */
    private fun sameServerAs(id: String, type: ServerType, baseUrl: String, instanceIds: List<String>): ServerConfig? =
        _servers.value.values.firstOrNull { existing ->
            existing.id != id && existing.type == type && (
                (type != ServerType.Dropbox && ServerAddress.sameServer(existing.baseUrl, baseUrl)) || existing.instanceIds.any { it in instanceIds }
                )
        }

    private fun persistServers() {
        val userId = currentUserId ?: return
        val serversList = _servers.value.values.filter { !it.type.isCatalogue }
        val key = PreferencesKey.UserScoped(userId, PreferencesKey.RegisteredServers.name)
        putKeepingUnknown(key, serversList, unknownServerEntries)
    }

    private fun persistServersFor(type: ServerType) {
        if (type.isCatalogue) persistCatalogueSources() else persistServers()
    }

    private fun persistCatalogueSources() {
        val userId = currentUserId ?: return
        val key = PreferencesKey.UserScoped(userId, PreferencesKey.CatalogueSources.name)
        putKeepingUnknown(key, _servers.value.values.filter { it.type.isCatalogue }, unknownCatalogueEntries)
    }

    private fun putKeepingUnknown(key: PreferencesKey, list: List<ServerConfig>, unknown: List<JsonElement>) {
        if (unknown.isEmpty()) preferences.putObject(key, list)
        else preferences.putString(key, JsonArray(list.map { serverJson.encodeToJsonElement(ServerConfig.serializer(), it) } + unknown).toString())
    }

    private fun persistCredentials() {
        val userId = currentUserId ?: return
        val credentialsList = _credentials.value.values.toList()
        val key = PreferencesKey.UserScoped(userId, PreferencesKey.ServerCredentials.name)
        preferences.putObject(key, credentialsList)
    }
}

private val serverJson = Json { ignoreUnknownKeys = true; coerceInputValues = true }

/**
 * Servers this build can read, and the entries whose type it does not know (a type from a newer build): those are
 * returned as parsed JSON (value and position in the list, not the original bytes) to be written back after the
 * known ones. A known-type entry that fails to decode is logged and kept the same way (hidden). Unreadable text is no servers.
 */
internal fun decodeServerList(text: String?, logger: Logger): Pair<List<ServerConfig>, List<JsonElement>> {
    val array = try {
        serverJson.parseToJsonElement(text ?: return emptyList<ServerConfig>() to emptyList()) as? JsonArray
    } catch (e: Exception) {
        null
    } ?: return emptyList<ServerConfig>() to emptyList()
    val known = mutableListOf<ServerConfig>()
    val unknown = mutableListOf<JsonElement>()
    for (element in array) {
        val type = ((element as? JsonObject)?.get("type") as? JsonPrimitive)?.contentOrNull
        if (type != null && ServerType.fromIdentifier(type) == null) {
            unknown += element
            continue
        }
        try {
            known += serverJson.decodeFromJsonElement(ServerConfig.serializer(), element)
        } catch (e: Exception) {
            // QA-BUG-0332: a newer build's entry (a new required field) is hidden, not dropped, so a downgrade's save keeps it.
            logger.w(e) { "Kept a stored server that could not be read, hidden" }
            unknown += element
        }
    }
    return known to unknown
}

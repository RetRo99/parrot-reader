package com.retro99.server.webdav

import com.github.michaelbull.result.fold
import com.retro99.base.result.AppError
import com.retro99.opds.implementation.transport.KtorOpdsTransport
import com.retro99.opds.implementation.transport.OpdsRouted
import com.retro99.opds.implementation.transport.catalogueHttpEngines
import com.retro99.preferences.api.*
import com.retro99.server.api.*
import com.retro99.user.api.ProfileWorkRegistry
import com.retro99.user.api.UserRegistry
import io.ktor.client.engine.HttpClientEngineFactory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single
import kotlin.time.Clock

@Single(binds = [ServerCatalogueRepositoryFactory::class, CatalogueWorkController::class, WebdavConnectionValidator::class])
class WebdavCatalogueRepositoryFactory(
    @Provided private val engines: HttpClientEngineFactory<*>,
    @Provided private val users: UserRegistry,
    @Provided private val credentials: OpdsCredentialStore,
    @Provided private val access: CatalogueAccessStore,
    private val preferences: Preferences,
    @Provided private val profileWork: ProfileWorkRegistry,
    @Provided private val serverAccess: ServerAccess,
) : ServerCatalogueRepositoryFactory, CatalogueWorkController, WebdavConnectionValidator {
    override val serverType = ServerType.Webdav
    private val catalogueEngines = catalogueHttpEngines(engines)

    private data class Key(val profileId: String, val sourceId: String)
    private data class Session(val repository: WebdavCatalogueRepository, val account: OpdsAccountDetails?)
    private val sessions = MutableStateFlow<Map<Key, Session>>(emptyMap())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** A property, not a constructor parameter: the generated Koin module must not have to supply it. */
    internal var now: () -> Long = { Clock.System.now().toEpochMilliseconds() }

    /** The same repository and transport as a registered server, without saving status or an account. */
    override suspend fun validate(address: String, account: OpdsAccountDetails?): CatalogueConnectionResult {
        val config = ServerConfig(id = "webdav-add-validation", name = "WebDAV", type = ServerType.Webdav, baseUrl = address, addedAt = 0)
        val engine = catalogueEngines.create()
        val transport = try {
            KtorOpdsTransport(engine, address, localRoot = currentCoroutineContext()[PendingServerAccess]?.config?.localAddress, routing = ::routed)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            engine.close()
            return CatalogueConnectionResult.Unreachable
        }
        val repository = WebdavCatalogueRepository(
            profileId = "webdav-add-validation",
            config = config,
            transport = transport,
            credentials = credentials,
            access = access,
            isCurrent = { true },
            now = { now() },
            accountOverride = { account },
            recordAccessUpdates = false,
        )
        return try {
            repository.getRoot().fold(
                success = { CatalogueConnectionResult.Accepted(null) },
                failure = { error ->
                    when (error) {
                        is AppError.ApiError -> when (error.message) {
                            "WebPage" -> CatalogueConnectionResult.WebPage
                            "NotCatalogue", CatalogueErrorKind.InvalidDocument.name, CatalogueErrorKind.NotFound.name -> CatalogueConnectionResult.NotCatalogue
                            // A valid 207 that holds more than a page is a server; browsing that folder says it is too large.
                            CatalogueErrorKind.TooLarge.name -> CatalogueConnectionResult.Accepted(null)
                            CatalogueErrorKind.SignInNeeded.name -> if (account == null) CatalogueConnectionResult.NeedsBasic else CatalogueConnectionResult.InvalidCredentials
                            "SignInUnsupportedRoot" -> CatalogueConnectionResult.UnsupportedSignIn(rootAnswered401 = true)
                            CatalogueErrorKind.SignInUnsupported.name -> CatalogueConnectionResult.UnsupportedSignIn(rootAnswered401 = false)
                            CatalogueErrorKind.Tls.name -> CatalogueConnectionResult.CertificateFailure
                            CatalogueErrorKind.Forbidden.name -> CatalogueConnectionResult.Forbidden
                            CatalogueErrorKind.RateLimited.name, CatalogueErrorKind.ServerError.name -> CatalogueConnectionResult.ServerTrouble
                            else -> CatalogueConnectionResult.Unreachable
                        }
                        else -> CatalogueConnectionResult.Unreachable
                    }
                },
            )
        } finally {
            repository.dispose()
        }
    }

    private fun registered(profileId: String, config: ServerConfig): Boolean =
        preferences.getObject<List<ServerConfig>>(PreferencesKey.UserScoped(profileId, PreferencesKey.CatalogueSources.name))
            .orEmpty().any { it == config && it.enabled && it.type == ServerType.Webdav }

    /** [url] as the person's local address and headers change it: see [ServerAccess.forRequest]. */
    private suspend fun routed(url: String): OpdsRouted {
        val r = serverAccess.forRequest(url)
        return OpdsRouted(r.url, r.headers.map { it.name to it.value }, movedToLocal = r.localOf != null, mainHeaders = r.mainHeaders.map { it.name to it.value }, localFailed = { r.localOf?.let(serverAccess::localFailed) })
    }

    override fun create(serverConfig: ServerConfig): ServerCatalogueRepository {
        require(serverConfig.type == ServerType.Webdav && serverConfig.enabled) { "Unsupported catalogue source" }
        val profileId = users.getActiveProfileId() ?: error("No active profile")
        check(registered(profileId, serverConfig)) { "Catalogue source is not registered for this profile" }
        val account = credentials.get(profileId, serverConfig.id)
        val key = Key(profileId, serverConfig.id)
        while (true) {
            val current = sessions.value
            val previous = current[key]
            if (previous?.repository?.config == serverConfig && previous.account == account && !previous.repository.isStopped) {
                if (profileWork.register(profileId, key) { cancel(profileId, key.sourceId) }) return previous.repository
                previous.repository.stop()
                throw CancellationException("Catalogue profile invalidated")
            }
            previous?.repository?.stop()
            val repository = WebdavCatalogueRepository(
                profileId, serverConfig,
                KtorOpdsTransport(catalogueEngines.create(), serverConfig.baseUrl, localRoot = serverConfig.localAddress, routing = ::routed),
                credentials, access,
                { users.getActiveProfileId() == profileId && registered(profileId, serverConfig) && credentials.get(profileId, serverConfig.id) == account },
                now = { now() },
            )
            if (sessions.compareAndSet(current, current + (key to Session(repository, account)))) {
                val sourceId = serverConfig.id
                if (!profileWork.register(profileId, key) { cancel(profileId, sourceId) }) {
                    sessions.update { if (it[key]?.repository === repository) it - key else it }
                    repository.stop()
                    throw CancellationException("Catalogue profile invalidated")
                }
                if (previous != null) scope.launch { previous.repository.dispose() }
                return repository
            }
            repository.stop()
        }
    }

    /** The server was turned off, moved or removed, or its account changed: its session ends. */
    override suspend fun cancel(profileId: String, sourceId: String) {
        val key = Key(profileId, sourceId)
        profileWork.unregister(profileId, key)
        sessions.getAndUpdate { it - key }[key]?.repository?.dispose()
    }
}

package com.retro99.catalogue.ui.browse

import com.retro99.catalogue.ui.navigation.CatalogueRouteReferences
import com.retro99.server.api.PublicCatalogueSources
import com.retro99.server.api.ServerRegistry
import com.retro99.server.api.CatalogueAccessProvider
import com.retro99.server.api.CatalogueAccessStore
import com.retro99.server.api.CatalogueAccountEditor
import com.retro99.server.api.CatalogueRepositoryProvider
import com.retro99.server.api.CatalogueSourceStatus
import com.retro99.server.api.CatalogueAccountVerifier
import com.retro99.server.api.CatalogueTarget
import com.retro99.server.api.CatalogueDocument
import com.retro99.server.api.CatalogueQuery
import com.retro99.base.result.AppResult
import com.retro99.base.result.AppError
import com.github.michaelbull.result.Err
import com.retro99.server.api.OpdsAccountDetails
import com.retro99.server.api.ServerAccessState
import com.retro99.server.api.ServerCatalogueRepository
import com.retro99.user.api.UserRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single
import kotlin.time.Clock

/** The catalogue a browser screen shows, while it can be browsed. */
data class CatalogueBrowseSource(val profileId: String, val name: String, val address: String, val listEntriesAreBooks: Boolean = false, val webdav: Boolean = false, val isPublicPreview: Boolean = false) {
    override fun toString() = "CatalogueBrowseSource(redacted)"
}

/** Everything the browser needs from outside the screen. */
interface CatalogueBrowseGateway {
    /**
     * The catalogue [sourceId] of the open profile; null as soon as it is turned off or removed
     * or belongs to no open profile.
     */
    fun observeSource(sourceId: String): Flow<CatalogueBrowseSource?>

    /** The catalogue's session, or null when it cannot be browsed (any more). */
    suspend fun repository(sourceId: String): ServerCatalogueRepository?
    suspend fun savePublicCatalogue(sourceId: String, profileId: String)
    suspend fun saveAccount(sourceId: String, details: OpdsAccountDetails)
    suspend fun checkAccount(sourceId: String, target: CatalogueTarget?, details: OpdsAccountDetails): AppResult<CatalogueDocument>
    suspend fun checkSearchAccount(sourceId: String, document: CatalogueDocument, query: CatalogueQuery, details: OpdsAccountDetails): AppResult<CatalogueDocument>
}

@Single(binds = [CatalogueBrowseGateway::class])
class RegistryCatalogueBrowseGateway(
    @Provided private val users: UserRegistry,
    @Provided private val sources: CatalogueAccessProvider,
    @Provided private val repositories: CatalogueRepositoryProvider,
    @Provided private val registry: ServerRegistry,
    @Provided private val accountEditor: CatalogueAccountEditor,
    private val references: CatalogueRouteReferences,
    @Provided private val status: CatalogueAccessStore,
) : CatalogueBrowseGateway {
    private val watching = MutableStateFlow(false)

    override fun observeSource(sourceId: String): Flow<CatalogueBrowseSource?> {
        watchReferences()
        return combine(users.observeActiveProfile(), sources.observeSources()) { profile, all ->
            val preset = PublicCatalogueSources.find(sourceId)
            val registeredId = preset?.let { PublicCatalogueSources.savedFor(it, all.map { source -> source.config })?.id } ?: sourceId
            val saved = all.firstOrNull { it.config.id == registeredId }
            val config = saved?.config ?: preset ?: PublicCatalogueSources.bundled.takeIf { it.id == sourceId }
            if (profile == null || config == null || !config.enabled || saved?.status?.access == ServerAccessState.TurnedOff) null
            else CatalogueBrowseSource(profile.id, config.name, config.baseUrl, config.listEntriesAreBooks,
                config.type == com.retro99.server.api.ServerType.Webdav, isPublicPreview = saved == null && sourceId != PublicCatalogueSources.BUNDLED_ID)
        }.distinctUntilChanged()
    }

    override suspend fun savePublicCatalogue(sourceId: String, profileId: String) {
        registry.savePublicCatalogue(requireNotNull(PublicCatalogueSources.find(sourceId))) { users.getActiveProfileId() == profileId }
    }

    override suspend fun repository(sourceId: String): ServerCatalogueRepository? = repositories.getRepository(sourceId)

    /**
     * Callers save only details the catalogue has just accepted, so the status says so at once.
     * Otherwise Libraries would go on showing "Sign in needed" until the next page is opened.
     */
    override suspend fun saveAccount(sourceId: String, details: OpdsAccountDetails) {
        val profileId = users.getActiveProfileId()
        accountEditor.saveAccount(sourceId, details)
        if (profileId != null && users.getActiveProfileId() == profileId) {
            status.recordSuccess(profileId, sourceId, details.username, Clock.System.now().toEpochMilliseconds())
        }
    }

    override suspend fun checkAccount(sourceId: String, target: CatalogueTarget?, details: OpdsAccountDetails): AppResult<CatalogueDocument> =
        (repository(sourceId) as? CatalogueAccountVerifier)?.checkAccount(target, details)
            ?: Err(AppError.ApiError(400, "SignInUnsupported"))

    override suspend fun checkSearchAccount(sourceId: String, document: CatalogueDocument, query: CatalogueQuery, details: OpdsAccountDetails): AppResult<CatalogueDocument> =
        (repository(sourceId) as? CatalogueAccountVerifier)?.checkSearchAccount(document, query, details)
            ?: Err(AppError.ApiError(400, "SignInUnsupported"))

    /**
     * Route references are made only by browser screens, and every browser screen observes its
     * catalogue through here first, so this starts before the first reference exists.
     */
    private fun watchReferences() {
        if (!watching.compareAndSet(expect = false, update = true)) return
        CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
            forgetStaleCatalogueReferences(references, users.observeActiveProfile().distinctUntilChanged { old, new -> old?.id == new?.id }, sources.observeSources())
        }
    }
}

/**
 * Keeps [references] in step with the catalogues: a profile change forgets everything, and a
 * catalogue that is turned off, removed or moved to another address loses its references.
 */
internal suspend fun forgetStaleCatalogueReferences(
    references: CatalogueRouteReferences,
    profiles: Flow<*>,
    sources: Flow<List<CatalogueSourceStatus>>,
) {
    coroutineScope {
        // The first value is the profile that is open now; only a change after it clears.
        launch { profiles.drop(1).collect { references.clear() } }
        launch {
            var browsable = emptyMap<String, String>()
            sources.collect { all ->
                val testable = all.filter { it.config.enabled && it.status.access != ServerAccessState.TurnedOff }
                val now = buildMap {
                    val configs = all.map { it.config }
                    for (preset in PublicCatalogueSources.all) {
                        val saved = PublicCatalogueSources.savedFor(preset, configs)
                        if (saved == null || testable.any { it.config.id == saved.id }) put(preset.id, saved?.baseUrl ?: preset.baseUrl)
                    }
                    testable.forEach { put(it.config.id, it.config.baseUrl) }
                }
                browsable.filter { (id, address) -> now[id] != address }.keys.forEach(references::forget)
                browsable = now
            }
        }
    }
}

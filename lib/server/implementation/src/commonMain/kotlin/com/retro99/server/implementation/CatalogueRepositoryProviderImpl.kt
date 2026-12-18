package com.retro99.server.implementation

import com.retro99.server.api.*
import kotlinx.coroutines.flow.map
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

@Single(binds = [CatalogueRepositoryProvider::class])
class CatalogueRepositoryProviderImpl(
    @Provided private val registry: ServerRegistry,
    @Provided private val factory: CatalogueRepositoryFactory,
    @Provided private val sources: CatalogueAccessProvider,
    @Provided private val bundled: Lazy<BundledClassicRepository>,
) : CatalogueRepositoryProvider {
    private fun supports(source: ServerConfig) = source.enabled && source.type.getCapabilities().supportsCatalogueBrowsing
    override fun observeRepositories() = sources.observeSources().map { sources -> sources.map { it.config }.filter(::supports).map(factory::create) }
    override suspend fun getRepositories() = registry.getAllServers().filter(::supports).map(factory::create)
    override suspend fun getRepository(sourceId: String): ServerCatalogueRepository? {
        if (sourceId == PublicCatalogueSources.BUNDLED_ID) return bundled.value
        val preset = PublicCatalogueSources.find(sourceId)
        val source = if (preset == null) registry.getServer(sourceId)
            else PublicCatalogueSources.savedFor(preset, registry.getAllServers()) ?: preset
        return source?.takeIf(::supports)?.let(factory::create)
    }
}

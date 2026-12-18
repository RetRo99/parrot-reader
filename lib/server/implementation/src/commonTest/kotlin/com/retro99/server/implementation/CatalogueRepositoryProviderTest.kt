package com.retro99.server.implementation

import com.retro99.base.result.AppResult
import com.retro99.preferences.testing.InMemoryPreferences
import com.retro99.server.api.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.runTest
import kotlin.test.*

class CatalogueRepositoryProviderTest {
    @Test fun enabled_registered_public_sources_do_not_need_authentication_or_library_factories() = runTest {
        val registry = registryWithOwnStores(InMemoryPreferences(), RegistryUser("a"))
        registry.addServerWithId("library", "Library", ServerType.Storyteller, "https://library.example")
        val public = registry.addServerWithId("public", "Books", ServerType.Opds, "https://books.example/opds/")
        val off = registry.addServerWithId("off", "Off", ServerType.Opds, "https://books.example/other/")
        registry.updateServer(off.copy(enabled = false))
        val guarded = object : ServerRegistry by registry {
            override fun observeAuthenticatedServers() = error("Catalogue provider must not observe authentication")
        }
        val calls = mutableListOf<String>()
        val factory = object : CatalogueRepositoryFactory {
            override fun create(serverConfig: ServerConfig): ServerCatalogueRepository {
                assertEquals(ServerType.Opds, serverConfig.type)
                calls += serverConfig.id
                return StubCatalogue(serverConfig.id)
            }
        }
        val sources = object : CatalogueAccessProvider {
            override fun observeSources() = registry.observeAllServers().map { it.map { CatalogueSourceStatus(it, CatalogueAccessStatus()) } }
        }
        val provider = CatalogueRepositoryProviderImpl(guarded, factory, sources, lazy { error("unused") })
        assertEquals(listOf(public.id), provider.observeRepositories().first().map { it.serverId })
        assertEquals(listOf(public.id), provider.getRepositories().map { it.serverId })
        assertNull(provider.getRepository("library"))
        assertNull(provider.getRepository("off"))
        assertEquals(listOf("public", "public"), calls)
        val preset = PublicCatalogueSources.idFor("wikisource-en")
        assertEquals(preset, provider.getRepository(preset)?.serverId)
        assertFalse(registry.getAllServers().any { it.id == preset })
        val config = assertNotNull(PublicCatalogueSources.find(preset))
        registry.savePublicCatalogue(config) { false }
        assertNull(registry.getServer(config.id))
        registry.savePublicCatalogue(config) { true }
        registry.savePublicCatalogue(config) { true }
        assertEquals(1, registry.getAllServers().count { it.id == preset })
        assertEquals(config, PublicCatalogueSources.sessionConfig(registry.getServer(preset)!!))
        registry.updateServer(registry.getServer(preset)!!.copy(enabled = false))
        assertNull(provider.getRepository(preset))
        registry.removeServer(preset)
        assertEquals(preset, provider.getRepository(preset)?.serverId)
        val legacy = registry.addServerWithId("legacy", "My existing source", ServerType.Opds, config.baseUrl)
        assertEquals(legacy.id, provider.getRepository(preset)?.serverId)
        registry.updateServer(legacy.copy(enabled = false))
        assertNull(provider.getRepository(preset))
        assertTrue(registry.getAuthenticatedServers().isEmpty())
    }

    @Test fun removing_a_public_shortcut_keeps_its_transfers_and_custom_source_removal_stops_them() = runTest {
        val prefs = InMemoryPreferences()
        val forgotten = mutableListOf<String>()
        val work = object : CatalogueWorkController {
            override suspend fun cancel(profileId: String, sourceId: String) { forgotten += sourceId }
        }
        val accounts = OpdsCredentialStoreImpl(prefs)
        val registry = ServerRegistryImpl(prefs, RegistryUser("a"), emptyList(), accounts,
            CatalogueAccessStoreImpl(prefs), listOf(work))
        val preset = PublicCatalogueSources.all.first()
        registry.savePublicCatalogue(preset) { true }
        registry.removeServer(preset.id)
        assertTrue(forgotten.isEmpty())
        val custom = registry.addServerWithId("private-opds", "Private", ServerType.Opds, "https://private.example/opds/")
        registry.removeServer(custom.id)
        // Custom-source work is fenced before and after the persistent removal.
        assertEquals(listOf(custom.id, custom.id), forgotten)
        forgotten.clear()
        registry.savePublicCatalogue(preset) { true }
        accounts.save("a", preset.id, OpdsAccountDetails("member", "test"))
        registry.removeServer(preset.id)
        assertEquals(listOf(preset.id, preset.id), forgotten)
    }

    @Test fun composite_uses_only_the_catalogue_specific_factory() {
        val factory = object : ServerCatalogueRepositoryFactory {
            override val serverType = ServerType.Opds
            override fun create(serverConfig: ServerConfig) = StubCatalogue(serverConfig.id)
        }
        val source = ServerConfig("source", "Books", ServerType.Opds, "https://books.example/", 0)
        assertEquals("source", CompositeServerCatalogueRepositoryFactory(listOf(factory)).create(source).serverId)
    }
}

private class StubCatalogue(override val serverId: String) : ServerCatalogueRepository {
    override suspend fun getRoot(): AppResult<CatalogueDocument> = error("unused")
    override suspend fun getDocument(target: CatalogueTarget): AppResult<CatalogueDocument> = error("unused")
    override suspend fun discoverSearch(document: CatalogueDocument): AppResult<CatalogueSearch?> = error("unused")
    override suspend fun search(search: CatalogueSearch, query: CatalogueQuery): AppResult<CatalogueDocument> = error("unused")
}

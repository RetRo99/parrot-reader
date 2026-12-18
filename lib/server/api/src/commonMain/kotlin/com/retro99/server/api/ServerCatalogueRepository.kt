package com.retro99.server.api

import com.retro99.base.result.AppResult
import kotlinx.coroutines.flow.Flow

interface ServerCatalogueRepository {
    val serverId: String
    suspend fun getRoot(): AppResult<CatalogueDocument>
    suspend fun getDocument(target: CatalogueTarget): AppResult<CatalogueDocument>
    suspend fun discoverSearch(document: CatalogueDocument): AppResult<CatalogueSearch?>
    suspend fun search(search: CatalogueSearch, query: CatalogueQuery): AppResult<CatalogueDocument>

    /**
     * A page of this catalogue by its address, for the book links Parrot ships with (the
     * starter books on an empty library). Null unless [address] is https on the catalogue's
     * own host, so a shipped link can never lead the session to another site.
     */
    fun pageAt(address: String): CatalogueTarget? = null
}

interface ServerCatalogueRepositoryFactory : ServerSpecificFactory<ServerCatalogueRepository>
interface CatalogueRepositoryFactory {
    fun create(serverConfig: ServerConfig): ServerCatalogueRepository
}
interface CatalogueRepositoryProvider {
    fun observeRepositories(): Flow<List<ServerCatalogueRepository>>
    suspend fun getRepositories(): List<ServerCatalogueRepository>
    suspend fun getRepository(sourceId: String): ServerCatalogueRepository?
}

/** Opaque implementation-owned references. They must not be put in navigation state or logs. */
interface CatalogueTarget
interface CatalogueSearch

/** Checks the requested page using ephemeral details, without storing them or populating caches. */
interface CatalogueAccountVerifier {
    suspend fun checkAccount(target: CatalogueTarget?, account: OpdsAccountDetails): AppResult<CatalogueDocument>
    suspend fun checkSearchAccount(document: CatalogueDocument, query: CatalogueQuery, account: OpdsAccountDetails): AppResult<CatalogueDocument>
}
data class CatalogueQuery(val text: String, val fields: Map<String, String> = emptyMap()) {
    override fun toString() = "CatalogueQuery(redacted)"
}

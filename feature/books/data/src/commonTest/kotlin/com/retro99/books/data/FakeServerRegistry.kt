package com.retro99.books.data

import com.retro99.server.api.ServerAuthState
import com.retro99.server.api.ServerConfig
import com.retro99.server.api.ServerCredentials
import com.retro99.server.api.ServerRegistry
import com.retro99.server.api.ServerType
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

/** Server entries by id and type; only the lookups the edit key needs. */
internal class FakeServerRegistry(vararg servers: Pair<String, ServerType>) : ServerRegistry {
    private val sources = servers.map { (id, type) -> ServerConfig(id, id, type, "https://$id.example", 0L) }
    override suspend fun getAllServers() = sources
    override fun observeAllServers() = flowOf(sources)
    override suspend fun getServer(serverId: String) = sources.find { it.id == serverId }
    override suspend fun addServer(name: String, type: ServerType, baseUrl: String, instanceIds: List<String>): ServerConfig = error("unused")
    override suspend fun addServerWithId(id: String, name: String, type: ServerType, baseUrl: String): ServerConfig = error("unused")
    override suspend fun updateServer(config: ServerConfig) = error("unused")
    override suspend fun removeServer(serverId: String) = error("unused")
    override fun observeAllAuthStates(): Flow<Map<String, ServerAuthState>> = error("unused")
    override fun observeAuthState(serverId: String): Flow<ServerAuthState> = error("unused")
    override suspend fun isAuthenticated(serverId: String): Boolean = error("unused")
    override fun observeAuthenticatedServers(): Flow<List<ServerConfig>> = error("unused")
    override suspend fun getAuthenticatedServers(): List<ServerConfig> = error("unused")
    override suspend fun saveCredentials(credentials: ServerCredentials) = error("unused")
    override suspend fun getCredentials(serverId: String): ServerCredentials? = error("unused")
    override suspend fun clearCredentials(serverId: String) = error("unused")
    override suspend fun clearAllCredentials() = error("unused")
    override suspend fun deactivateServer(serverId: String) = error("unused")
}

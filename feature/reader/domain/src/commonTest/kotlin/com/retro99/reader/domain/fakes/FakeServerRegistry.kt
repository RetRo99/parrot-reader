package com.retro99.reader.domain.fakes

import com.retro99.server.api.ServerAuthState
import com.retro99.server.api.ServerConfig
import com.retro99.server.api.ServerCredentials
import com.retro99.server.api.ServerRegistry
import com.retro99.server.api.ServerType
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

/** A registry that only knows [servers] by id; nothing else of it is used in these tests. */
class FakeServerRegistry(vararg servers: ServerConfig) : ServerRegistry {
    private val byId = servers.associateBy { it.id }

    constructor(id: String, type: ServerType) : this(ServerConfig(id, id, type, "", 0L))

    override fun observeAllServers(): Flow<List<ServerConfig>> = flowOf(byId.values.toList())
    override suspend fun getAllServers() = byId.values.toList()
    override suspend fun getServer(serverId: String): ServerConfig? = byId[serverId]
    override suspend fun addServer(name: String, type: ServerType, baseUrl: String, instanceIds: List<String>): ServerConfig = TODO()
    override suspend fun addServerWithId(id: String, name: String, type: ServerType, baseUrl: String): ServerConfig = TODO()
    override suspend fun updateServer(config: ServerConfig) = TODO()
    override suspend fun removeServer(serverId: String) = TODO()
    override fun observeAllAuthStates(): Flow<Map<String, ServerAuthState>> = TODO()
    override fun observeAuthState(serverId: String): Flow<ServerAuthState> = TODO()
    override suspend fun isAuthenticated(serverId: String): Boolean = TODO()
    override fun observeAuthenticatedServers(): Flow<List<ServerConfig>> = TODO()
    override suspend fun getAuthenticatedServers(): List<ServerConfig> = TODO()
    override suspend fun saveCredentials(credentials: ServerCredentials) = TODO()
    override suspend fun getCredentials(serverId: String): ServerCredentials? = TODO()
    override suspend fun clearCredentials(serverId: String) = TODO()
    override suspend fun clearAllCredentials() = TODO()
    override suspend fun deactivateServer(serverId: String) = TODO()
}

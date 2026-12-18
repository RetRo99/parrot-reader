package com.retro99.server.kosync

import com.retro99.server.api.DuplicateServerException
import com.retro99.server.api.ServerAuthState
import com.retro99.server.api.ServerConfig
import com.retro99.server.api.ServerCredentials
import com.retro99.server.api.ServerRegistry
import com.retro99.server.api.ServerType
import com.retro99.sync.domain.SyncRepository
import com.retro99.sync.domain.SyncRequest
import com.retro99.sync.domain.SyncResult
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.emptyFlow

/** A registry that keeps what it is given: servers and their logins. */
internal class MutableServerRegistry(servers: List<ServerConfig> = emptyList(), logins: Map<String, ServerCredentials> = emptyMap()) : ServerRegistry {
    val servers = MutableStateFlow(servers)
    val logins = MutableStateFlow(logins)
    private var next = 1

    override fun observeAllServers(): Flow<List<ServerConfig>> = servers
    override suspend fun getAllServers(): List<ServerConfig> = servers.value
    override suspend fun addServer(name: String, type: ServerType, baseUrl: String, instanceIds: List<String>): ServerConfig {
        if (servers.value.any { it.type == type && it.baseUrl == baseUrl }) throw DuplicateServerException(servers.value.first { it.baseUrl == baseUrl }.id)
        return ServerConfig(id = "kosync-${next++}", name = name, type = type, baseUrl = baseUrl, addedAt = 1L).also { servers.value = servers.value + it }
    }
    override suspend fun addServerWithId(id: String, name: String, type: ServerType, baseUrl: String): ServerConfig = error("unused")
    override suspend fun updateServer(config: ServerConfig) { servers.value = servers.value.map { if (it.id == config.id) config else it } }
    override suspend fun removeServer(serverId: String) { servers.value = servers.value.filter { it.id != serverId }; logins.value = logins.value - serverId }
    override suspend fun getServer(serverId: String): ServerConfig? = servers.value.firstOrNull { it.id == serverId }
    override fun observeAllAuthStates(): Flow<Map<String, ServerAuthState>> = emptyFlow()
    override fun observeAuthState(serverId: String): Flow<ServerAuthState> = emptyFlow()
    override suspend fun isAuthenticated(serverId: String): Boolean = serverId in logins.value
    override fun observeAuthenticatedServers(): Flow<List<ServerConfig>> = servers.map { list -> list.filter { it.id in logins.value } }
    override suspend fun getAuthenticatedServers(): List<ServerConfig> = servers.value.filter { it.id in logins.value }
    override suspend fun saveCredentials(credentials: ServerCredentials) { logins.value = logins.value + (credentials.serverId to credentials) }
    override suspend fun getCredentials(serverId: String): ServerCredentials? = logins.value[serverId]
    override suspend fun clearCredentials(serverId: String) { logins.value = logins.value - serverId }
    override suspend fun clearAllCredentials() { logins.value = emptyMap() }
    override suspend fun deactivateServer(serverId: String) = Unit
}

/** The sync repository as the account service sees it: the issues map, and the requests it was asked for. */
internal class IssueRepository(var result: SyncResult = SyncResult.Completed(0, 0, 0)) : SyncRepository {
    val issues = MutableStateFlow<Map<String, String>>(emptyMap())
    val requests = mutableListOf<SyncRequest>()

    /** Runs inside requestSync, to let a test report trouble the way the adapter does mid-run. */
    var during: () -> Unit = {}

    override suspend fun sync(): SyncResult = result
    override fun observeDestinationIssues(): Flow<Map<String, String>> = issues
    override suspend fun requestSync(request: SyncRequest): SyncResult {
        requests += request
        during()
        return result
    }
}

package com.retro99.server.api

import kotlinx.coroutines.flow.Flow

/**
 * Central registry for managing multiple server connections.
 * Handles server configuration, authentication state, and active server selection.
 */
interface ServerRegistry {

    /** The account's address salt ([AddressSalt]) as this phone holds it; null until Parrot Cloud has handed it over. */
    suspend fun addressSalt(): ByteArray? = null

    // ==================== Server Management ====================

    /**
     * Observe all registered servers.
     */
    fun observeAllServers(): Flow<List<ServerConfig>>

    /**
     * Get all registered servers (suspend version).
     */
    suspend fun getAllServers(): List<ServerConfig>

    /**
     * Add a new server to the registry.
     * @param instanceIds ids the server returned while signing in that are unique to its
     * installation; another entry of the same type sharing one is the same server.
     * @return The created ServerConfig with generated ID
     * @throws DuplicateServerException when an entry of the same type has the same address
     * or shares an instance id.
     */
    suspend fun addServer(
        name: String,
        type: ServerType,
        baseUrl: String,
        instanceIds: List<String> = emptyList(),
    ): ServerConfig

    /** Publishes a fully configured pulled server only while [canApply] accepts the current profile's entries. */
    suspend fun addServerIf(
        definition: SourceDefinition,
        type: ServerType,
        canApply: (Collection<ServerConfig>) -> Boolean,
    ): ServerConfig? {
        if (!canApply(getAllServers())) return null
        val added = addServer(definition.name, type, definition.url, definition.instanceIds)
        val configured = definition.initialConfig(added)
        if (configured != added) updateServer(configured)
        return configured
    }

    /** Saves a built-in public catalogue under its stable source ID, if this profile has not already saved it. */
    suspend fun savePublicCatalogue(source: ServerConfig, canApply: () -> Boolean) {
        require(PublicCatalogueSources.find(source.id) == source)
        if (!canApply() || PublicCatalogueSources.savedFor(source, getAllServers()) != null || !canApply()) return
        val added = addServerWithId(source.id, source.name, source.type, source.baseUrl)
        updateServer(source.copy(addedAt = added.addedAt))
    }

    /**
     * Add a new server with a specific ID.
     * Used for special servers like Local that need a fixed ID.
     * @return The created ServerConfig with the specified ID
     */
    suspend fun addServerWithId(
        id: String,
        name: String,
        type: ServerType,
        baseUrl: String,
    ): ServerConfig

    /**
     * Update an existing server's configuration.
     * @throws DuplicateServerException when a library server's new address is one another
     * entry of the same type already uses.
     */
    suspend fun updateServer(config: ServerConfig)

    /**
     * Remove a server and its credentials from the registry.
     */
    suspend fun removeServer(serverId: String)

    /**
     * [updateServer] only while the entry is still exactly [expected], checked and written in one step (a sync pass applying a pulled
     * row must not overwrite what the person saved since it read the entry). [canApply] also checks the current set of entries
     * before any catalogue work is stopped. False: either check failed.
     * shortcut: this default checks and writes in two steps; the real registry does it under its lock.
     */
    suspend fun updateServerIf(
        expected: ServerConfig,
        config: ServerConfig,
        canApply: (Collection<ServerConfig>) -> Boolean = { true },
    ): Boolean {
        if (getServer(expected.id) != expected || !canApply(getAllServers())) return false
        updateServer(config)
        return true
    }

    /** [removeServer] only while the entry is still exactly [expected], in one step like [updateServerIf]. */
    suspend fun removeServerIf(
        expected: ServerConfig,
        canApply: (Collection<ServerConfig>) -> Boolean = { true },
    ): Boolean {
        if (getServer(expected.id) != expected || !canApply(getAllServers())) return false
        removeServer(expected.id)
        return true
    }

    /**
     * Get a specific server by ID.
     */
    suspend fun getServer(serverId: String): ServerConfig?

    // ==================== Authentication State ====================

    /**
     * Observe authentication state for all servers.
     */
    fun observeAllAuthStates(): Flow<Map<String, ServerAuthState>>

    /**
     * Observe authentication state for a specific server.
     */
    fun observeAuthState(serverId: String): Flow<ServerAuthState>

    /**
     * Check if a server is currently authenticated.
     */
    suspend fun isAuthenticated(serverId: String): Boolean

    /**
     * Get only servers that are currently authenticated.
     */
    fun observeAuthenticatedServers(): Flow<List<ServerConfig>>

    /**
     * Get authenticated servers (suspend version).
     */
    suspend fun getAuthenticatedServers(): List<ServerConfig>

    // ==================== Credentials Management ====================

    /**
     * Store credentials after successful login.
     */
    suspend fun saveCredentials(credentials: ServerCredentials)

    /**
     * Get credentials for a specific server.
     */
    suspend fun getCredentials(serverId: String): ServerCredentials?

    /**
     * Clear credentials for a specific server (logout).
     */
    suspend fun clearCredentials(serverId: String)

    /**
     * Clear all credentials (logout from all servers).
     */
    suspend fun clearAllCredentials()

    suspend fun deactivateServer(serverId: String)
}

/**
 * A new library server entry, or a new address for one, would duplicate [existingServerId],
 * an entry already in the registry. Nothing was saved.
 */
class DuplicateServerException(val existingServerId: String) :
    IllegalStateException("This server is already in Parrot.")

package com.retro99.server.dropbox

import com.retro99.base.server.ServerType
import com.retro99.server.api.ServerCredentials
import com.retro99.server.api.ServerRegistry
import com.retro99.server.api.SourceDefinition
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

sealed interface DropboxConnectOutcome {
    /** A new account became a server. */
    class Connected(val serverId: String) : DropboxConnectOutcome

    /** A server of this account already existed; it holds the new token now. */
    class Reconnected(val serverId: String) : DropboxConnectOutcome

    /** A reconnect was asked for one account and Dropbox signed in another; nothing changed. */
    data object OtherAccount : DropboxConnectOutcome

    /** Dropbox sent no account id, so no server can be told from another. Nothing changed. */
    data object NoAccount : DropboxConnectOutcome
}

/**
 * What a finished sign-in ([DropboxOAuth.exchangeCode]) does to the registry: adds the server or
 * stores the new token, and the reverse. Only the refresh token is kept, with no expiry.
 */
@Single
class DropboxConnection(
    @Provided private val registry: ServerRegistry,
    @Provided private val libraries: DropboxLibraries,
    @Provided private val clearer: DropboxDataClearer,
    @Provided private val sync: DropboxSync,
    @Provided private val tokens: DropboxTokenStorage,
) {
    /** [reconnectServerId] names the server the user is reconnecting, if any. */
    suspend fun connect(grant: DropboxTokenGrant, reconnectServerId: String? = null): DropboxConnectOutcome {
        val account = grant.accountId?.takeIf { it.isNotBlank() } ?: return DropboxConnectOutcome.NoAccount
        val servers = registry.getAllServers().filter { it.type == ServerType.Dropbox }
        val asked = servers.firstOrNull { it.id == reconnectServerId }
        if (asked != null && account !in asked.instanceIds) return DropboxConnectOutcome.OtherAccount
        val existing = asked ?: servers.firstOrNull { account in it.instanceIds }
        // Seal first: a seal that throws must not leave a server row with no credentials.
        val sealed = tokens.seal(grant.refreshToken)
        val serverId = existing?.id ?: registry.addServer("Dropbox", ServerType.Dropbox, BASE_URL, listOf(account)).id
        registry.saveCredentials(ServerCredentials(serverId, "Dropbox", accessToken = "", refreshToken = sealed, expiresAt = null))
        libraries.wroteScope(serverId, grant.writeGranted)
        if (existing == null) return DropboxConnectOutcome.Connected(serverId)
        libraries.reconnected(serverId)
        return DropboxConnectOutcome.Reconnected(serverId)
    }

    /**
     * Removes the server with its token, rows, shelf and scan state. The token is
     * first revoked at Dropbox; best effort, so being offline never keeps it here.
     */
    suspend fun disconnect(serverId: String) {
        // A scan still running would write rows back after the clear, or meet a revoked token: end it first.
        sync.stop(serverId)
        libraries.revoke(serverId)
        clearer.clearDataForServer(serverId)
        registry.removeServer(serverId)
    }

    private companion object {
        const val BASE_URL = SourceDefinition.DROPBOX_URL
    }
}

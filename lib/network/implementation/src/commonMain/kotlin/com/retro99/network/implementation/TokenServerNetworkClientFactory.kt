package com.retro99.network.implementation

import com.retro99.server.api.ServerConfig
import com.retro99.server.api.ServerNetworkClient
import com.retro99.server.api.ServerNetworkClientFactory
import com.retro99.server.api.ServerTokenProvider
import com.retro99.server.api.ServerType

/** Clients for one [serverType] whose requests carry the server's stored bearer token (Storyteller, Audiobookshelf). */
class TokenServerNetworkClientFactory(
    override val serverType: ServerType,
    private val serverNetworkClientBuilder: ServerNetworkClientBuilder,
    private val tokenProvider: ServerTokenProvider,
) : ServerNetworkClientFactory {

    override fun create(serverConfig: ServerConfig): ServerNetworkClient {
        require(serverConfig.type == serverType) { "This factory only creates clients for $serverType servers" }
        return serverNetworkClientBuilder.build(
            serverId = serverConfig.id,
            baseUrl = serverConfig.baseUrl,
            tokenProvider = { tokenProvider.requireToken(serverConfig.id) },
            onTokenRejected = { token -> tokenProvider.rejectToken(serverConfig.id, token) },
        )
    }
}

/** Thrown instead of sending a request that has no sign-in to carry; the client turns it into an auth error. */
internal class SignInRequiredException : IllegalStateException("No valid sign-in for this server: sign in again")

/** The server's bearer token; a request with none is not sent (it would only come back 401), so the person is asked to sign in again. */
internal suspend fun ServerTokenProvider.requireToken(serverId: String): String =
    getToken(serverId) ?: throw SignInRequiredException()

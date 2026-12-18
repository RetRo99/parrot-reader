package com.retro99.network.implementation

import com.retro99.analytics.api.Analytics
import com.retro99.server.api.ServerAccess
import com.retro99.server.api.ServerNetworkClient
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single
import retro99.network.api.DownloadRequest
import retro99.network.api.NetworkClient
import retro99.network.api.QueryParamsScope

/**
 * Factory for creating ServerNetworkClient instances with per-server configuration.
 * Each server gets its own NetworkClient with per-server base URL and authentication.
 *
 * This is the implementation factory - it creates the actual network client instances.
 * It's different from ServerNetworkClientFactory interface which is the per-server-type factory.
 */
@Single
class ServerNetworkClientBuilder(
    @Provided private val serverHttpClientFactory: ServerHttpClientFactory,
    @Provided private val analytics: Analytics,
    @Provided private val serverAccess: ServerAccess,
) {
    /**
     * Creates a ServerNetworkClient for a specific server.
     *
     * @param serverId The unique identifier for this server
     * @param baseUrl The base URL for this server
     * @param tokenProvider A suspend function that returns the current auth token
     * @param onTokenRejected Called with the token of every request the server answered 401
     */
    fun build(
        serverId: String,
        baseUrl: String,
        onTokenRejected: suspend (String) -> Unit = {},
        tokenProvider: suspend () -> String?, // last: callers pass it as a trailing lambda
    ): ServerNetworkClient {
        val httpClient = serverHttpClientFactory.create(tokenProvider, onTokenRejected)

        val networkClient = KtorNetworkClient(
            httpClient = httpClient,
            baseUrlProvider = { baseUrl },
            analytics = analytics,
        )

        return DelegatingServerNetworkClient(
            serverId = serverId,
            baseUrl = baseUrl,
            delegate = networkClient,
            tokenProvider = tokenProvider,
            serverAccess = serverAccess,
        )
    }
}

/**
 * ServerNetworkClient implementation that delegates to a NetworkClient.
 */
private class DelegatingServerNetworkClient(
    override val serverId: String,
    override val baseUrl: String,
    private val delegate: KtorNetworkClient,
    private val tokenProvider: suspend () -> String?,
    private val serverAccess: ServerAccess,
) : ServerNetworkClient, NetworkClient by delegate {
    // Same header the Auth plugin in ServerHttpClientFactory sends (sendWithoutRequest).
    override suspend fun downloadRequest(
        path: String,
        queryBuilder: QueryParamsScope.() -> Unit,
    ): DownloadRequest? {
        // The same address and custom headers the plugin gives a request that goes through the client.
        val routed = serverAccess.forRequest(delegate.buildUrl(path, queryBuilder))
        return DownloadRequest(
            url = routed.url,
            headers = routed.headers.associate { it.name to it.value } +
                // No sign-in: null, as for any client that cannot say; the caller falls back to a request through this client.
                (try { tokenProvider() } catch (_: SignInRequiredException) { return null })
                    ?.let { token -> mapOf("Authorization" to "Bearer $token") }.orEmpty(),
        )
    }
}


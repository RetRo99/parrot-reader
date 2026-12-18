package com.retro99.server.api

/**
 * Provides authentication tokens for specific servers.
 */
interface ServerTokenProvider {
    /**
     * Get the bearer token for a specific server.
     * @return Token string or null if not authenticated
     */
    suspend fun getToken(serverId: String): String?

    /**
     * Refresh the token for a specific server.
     * @return New token or null if refresh failed
     */
    suspend fun refreshToken(serverId: String): String?

    /**
     * The server answered 401 to a request that carried [token]: mark that sign-in expired, so the server shows "sign in again"
     * (or, with a refresh token, the next [getToken] renews). A [token] that is no longer the stored one is ignored.
     */
    suspend fun rejectToken(serverId: String, token: String) {}
}

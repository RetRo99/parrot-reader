package com.retro99.server.implementation

import com.github.michaelbull.result.get
import com.github.michaelbull.result.getError
import com.retro99.base.result.AppError
import com.retro99.server.api.ServerAuthenticatorFactory
import com.retro99.server.api.ServerCredentials
import com.retro99.server.api.ServerRegistry
import com.retro99.server.api.ServerTokenProvider
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Clock
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

@Single(binds = [ServerTokenProvider::class])
class ServerTokenProviderImpl(
    private val serverRegistry: ServerRegistry,
    @Provided private val authenticators: ServerAuthenticatorFactory,
) : ServerTokenProvider {

    /** One renewal at a time per server, so requests that meet an expired token together renew it once and another server never waits. */
    private val renewals = mutableMapOf<String, Mutex>()
    private val renewalsGuard = Mutex()

    private suspend fun lockFor(serverId: String): Mutex = renewalsGuard.withLock { renewals.getOrPut(serverId) { Mutex() } }

    override suspend fun getToken(serverId: String): String? {
        val credentials = serverRegistry.getCredentials(serverId) ?: return null
        return if (credentials.isExpired()) refreshToken(serverId) else credentials.accessToken
    }

    override suspend fun rejectToken(serverId: String, token: String) = lockFor(serverId).withLock {
        val credentials = serverRegistry.getCredentials(serverId) ?: return@withLock
        // A newer token may already have replaced the rejected one.
        if (credentials.accessToken != token || credentials.isExpired()) return@withLock
        serverRegistry.saveCredentials(credentials.copy(expiresAt = Clock.System.now().toEpochMilliseconds() - 1))
    }

    /**
     * Renews with the stored refresh token. Null when there is none (Storyteller issues none and the app keeps no password, so
     * its expired token stays expired and the server shows "sign in again", state TokenExpired) or the server rejects it (the
     * refresh token is then dropped, so the server shows "sign in again"). When the server cannot be asked (offline, 5xx) the
     * state stays as it was and the old token is returned: the request then fails as the network error it is.
     */
    override suspend fun refreshToken(serverId: String): String? = lockFor(serverId).withLock {
        val server = serverRegistry.getServer(serverId) ?: return null
        val credentials = serverRegistry.getCredentials(serverId) ?: return null
        // Another request renewed it while this one waited.
        if (!credentials.isExpired()) return credentials.accessToken
        val refreshToken = credentials.refreshToken ?: return null

        val answer = try {
            authenticators.create(server.type).refreshToken(server.baseUrl, refreshToken)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return credentials.accessToken
        }
        val renewed = answer.get()
        if (renewed == null) {
            if (answer.getError().isRejection()) serverRegistry.saveCredentials(credentials.copy(refreshToken = null)) else return credentials.accessToken
            return null
        }

        serverRegistry.saveCredentials(
            renewed.copy(
                serverId = serverId,
                username = credentials.username,
                refreshToken = renewed.refreshToken ?: refreshToken,
            ),
        )
        renewed.accessToken
    }

    /** Only the server saying no means signed out; a network failure, a 5xx or an answer that cannot be read does not. */
    private fun AppError?.isRejection() = this is AppError.AuthError || (this is AppError.ApiError && code in 400..403)

    private fun ServerCredentials.isExpired(): Boolean =
        expiresAt?.let { it < Clock.System.now().toEpochMilliseconds() } == true
}

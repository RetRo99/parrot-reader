package com.retro99.server.dropbox

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.TimeSource

/**
 * The access token lives here, in memory, and nowhere else. Only the refresh token is ever
 * stored, so an expired access token never makes the server look signed out.
 */
class DropboxTokens(
    private val oauth: DropboxOAuth,
    private val refreshToken: String,
    private val nowMs: () -> Long = monotonicNowMs(),
) {
    private val mutex = Mutex()
    private var token: String? = null
    private var expiresAtMs = 0L

    suspend fun accessToken(): String = mutex.withLock {
        val current = token
        if (current != null && nowMs() < expiresAtMs - REFRESH_MARGIN_MS) return current
        val fresh = oauth.refresh(refreshToken)
        token = fresh.accessToken
        expiresAtMs = nowMs() + fresh.expiresInSeconds * 1000
        fresh.accessToken
    }

    /** Called after a 401: the next [accessToken] fetches a new one. */
    suspend fun invalidate() = mutex.withLock { token = null }

    private companion object {
        const val REFRESH_MARGIN_MS = 5 * 60 * 1000L

        fun monotonicNowMs(): () -> Long {
            val start = TimeSource.Monotonic.markNow()
            return { start.elapsedNow().inWholeMilliseconds }
        }
    }
}

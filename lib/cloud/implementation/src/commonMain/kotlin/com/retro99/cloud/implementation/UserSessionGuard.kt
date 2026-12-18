package com.retro99.cloud.implementation

import io.github.jan.supabase.auth.status.SessionStatus
import io.ktor.client.plugins.api.createClientPlugin
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.encodedPath
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * Marks the one request that goes out signed out, with the publishable key: POST /rest/v1/rpc/get_cloud_signup_open.
 * The guard removes the marker and lets only that request through; on any other call the marker changes nothing.
 */
const val PUBLIC_REQUEST_HEADER = "X-Parrot-Public-Request"

private const val SIGN_UP_STATUS_PATH = "/rest/v1/rpc/get_cloud_signup_open"

/** A user request was not sent because there is no user session to send it with. */
class CloudSessionRequiredException : IllegalStateException("No Parrot Cloud session for a user request")

/**
 * supabase-kt sends the publishable key as the bearer whenever its session is not
 * Authenticated: still loading, refreshing after a failure, or signed out. PostgREST
 * then runs the call as anon and answers 401 / 42501. Such a request waits here for the
 * session and goes out with its token, or is not sent at all.
 */
internal fun userSessionGuard(
    publishableKey: String,
    timeout: Duration = USER_SESSION_WAIT,
    sessionStatus: () -> StateFlow<SessionStatus>,
) = createClientPlugin("ParrotUserSessionGuard") {
    onRequest { request, _ ->
        if (!request.url.encodedPath.contains("/rest/v1/")) return@onRequest
        if (request.headers.contains(PUBLIC_REQUEST_HEADER)) {
            request.headers.remove(PUBLIC_REQUEST_HEADER)
            // Only the sign-up status check may go out signed out; the marker opens nothing else.
            if (request.method == HttpMethod.Post && request.url.encodedPath.endsWith(SIGN_UP_STATUS_PATH)) return@onRequest
        }
        val bearer = request.headers[HttpHeaders.Authorization]
        if (bearer != null && bearer != "Bearer $publishableKey") return@onRequest
        val token = awaitUserAccessToken(sessionStatus(), timeout)
            ?: throw CloudSessionRequiredException()
        request.headers[HttpHeaders.Authorization] = "Bearer $token"
    }
}

/** The user's token once the session has settled; null when signed out or it never settles. */
internal suspend fun awaitUserAccessToken(status: StateFlow<SessionStatus>, timeout: Duration): String? {
    val settled = withTimeoutOrNull(timeout) {
        status.first { it !is SessionStatus.Initializing && it !is SessionStatus.RefreshFailure }
    }
    return (settled as? SessionStatus.Authenticated)?.session?.accessToken
}

// Covers a cold-start refresh and one 10 s supabase-kt refresh retry.
private val USER_SESSION_WAIT = 15.seconds

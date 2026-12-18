package com.retro99.network.implementation

import com.github.michaelbull.result.Ok
import com.retro99.base.network.classifyNetworkFailure
import com.retro99.base.network.isUnreachable
import com.retro99.base.result.AppError
import com.retro99.base.result.AppResult
import com.retro99.server.api.ServerProbeOutcome
import com.retro99.server.api.ServerValidationResult
import io.ktor.client.HttpClient
import io.ktor.client.call.NoTransformationFoundException
import io.ktor.client.request.get
import io.ktor.http.HttpStatusCode
import io.ktor.http.isSuccess
import kotlinx.io.IOException
import kotlinx.serialization.SerializationException
import kotlin.coroutines.cancellation.CancellationException

// Sign-in plumbing the Storyteller and Audiobookshelf authenticators share.

/** A sign-in the server answered with [status] other than success. */
fun signInFailure(status: HttpStatusCode): AppError.AuthError =
    if (status == HttpStatusCode.Unauthorized || status == HttpStatusCode.Forbidden) {
        AppError.AuthError("Invalid credentials", isInvalidCredentials = true)
    } else {
        AppError.AuthError("Login failed: $status")
    }

/** A sign-in that threw: an answer Parrot cannot read, a transport failure, or something unexpected. */
fun signInError(e: Exception): AppError = when {
    e is NoTransformationFoundException || generateSequence<Throwable>(e) { it.cause }.any { it is SerializationException } ->
        AppError.AuthError("Server returned an unexpected response")
    else -> e.toNetworkError() ?: AppError.UnknownError(e)
}

/** A transport failure as a NetworkError; null when [this] is not one. Any IOException counts. */
fun Exception.toNetworkError(): AppError.NetworkError? {
    val failure = classifyNetworkFailure(this)
    if (!failure.isExpectedFailure && this !is IOException) return null
    return AppError.NetworkError(
        throwable = this,
        isConnectivity = failure.isConnectivity,
        isTimeout = failure.isTimeout,
        isExpectedFailure = failure.isExpectedFailure,
    )
}

/** An address check that threw: no answer means unreachable, anything else is not this kind of server. */
fun probeFailure(e: Exception): ServerProbeOutcome =
    if (classifyNetworkFailure(e).isUnreachable) ServerProbeOutcome.Unreachable else ServerProbeOutcome.Mismatch

/** Asks [url]; any success means [serverName] answered. */
suspend fun HttpClient.validateServer(url: String, serverName: String): AppResult<ServerValidationResult> = try {
    val response = get(url)
    Ok(
        if (response.status.isSuccess()) {
            ServerValidationResult(isValid = true, serverVersion = null, serverName = serverName, errorMessage = null)
        } else {
            ServerValidationResult(isValid = false, serverVersion = null, serverName = null, errorMessage = "Server returned ${response.status}")
        },
    )
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    Ok(ServerValidationResult(isValid = false, serverVersion = null, serverName = null, errorMessage = e.message))
}

package com.retro99.server.kosync

import com.github.michaelbull.result.Err
import com.github.michaelbull.result.Ok
import com.retro99.base.result.AppError
import com.retro99.base.result.AppResult
import com.retro99.server.api.ServerAuthenticator
import com.retro99.server.api.ServerCredentials
import com.retro99.server.api.ServerProbeOutcome
import com.retro99.server.api.ServerType
import com.retro99.server.api.ServerValidationResult
import org.koin.core.annotation.Factory

/**
 * Sign-in for a kosync server. The password is hashed here and goes no further: the stored credential is
 * the MD5 key as `accessToken`, which is what the protocol sends on every call.
 */
@Factory
class KosyncAuthenticator(
    private val apis: KosyncApiProvider,
) : ServerAuthenticator {

    override val serverType: ServerType = ServerType.Kosync

    override suspend fun login(baseUrl: String, username: String, password: String): AppResult<ServerCredentials> =
        when (val result = signIn(baseUrl, username, password)) {
            is KosyncResult.Success -> Ok(result.value)
            is KosyncResult.Failure -> Err(result.error.toAppError())
        }

    /** The typed sign-in, for the screen that needs to tell a wrong password from a server that is down. */
    suspend fun signIn(baseUrl: String, username: String, password: String): KosyncResult<ServerCredentials> {
        val auth = KosyncAuth(username, kosyncKey(password))
        return when (val result = apis.create(baseUrl).authenticate(auth)) {
            is KosyncResult.Success -> KosyncResult.Success(credentials(auth))
            is KosyncResult.Failure -> result
        }
    }

    /** Creates the user on the server, then returns the credentials to store. */
    suspend fun signUp(baseUrl: String, username: String, password: String): KosyncResult<ServerCredentials> {
        val auth = KosyncAuth(username, kosyncKey(password))
        return when (val result = apis.create(baseUrl).register(username, auth.key)) {
            is KosyncResult.Success -> KosyncResult.Success(credentials(auth))
            is KosyncResult.Failure -> result
        }
    }

    // Not a token: the key does not expire and there is nothing to refresh.
    override suspend fun refreshToken(baseUrl: String, refreshToken: String): AppResult<ServerCredentials> =
        Err(AppError.AuthError("A KOReader sync login does not expire"))

    override suspend fun validateServer(baseUrl: String): AppResult<ServerValidationResult> {
        val valid = apis.create(baseUrl).healthcheck() is KosyncResult.Success
        return Ok(
            ServerValidationResult(
                isValid = valid,
                serverVersion = null,
                serverName = if (valid) ServerType.Kosync.displayName else null,
                errorMessage = if (valid) null else "Not a KOReader sync server",
            ),
        )
    }

    override suspend fun probe(baseUrl: String): ServerProbeOutcome = when (val result = apis.create(baseUrl).healthcheck()) {
        is KosyncResult.Success -> ServerProbeOutcome.Match()
        is KosyncResult.Failure -> if (result.error is KosyncError.Unreachable) ServerProbeOutcome.Unreachable else ServerProbeOutcome.Mismatch
    }

    private fun credentials(auth: KosyncAuth) = ServerCredentials(
        serverId = "", // Set by the caller, as for the other servers.
        username = auth.username,
        accessToken = auth.key,
    )
}

/**
 * What a failed kosync call is, in the app's error type. Never carries the key. Only a 401 is an [AppError.AuthError]
 * ("sign in again"); a server that is down is a network error, one that answered wrongly an api error with its status.
 */
fun KosyncError.toAppError(): AppError = when (this) {
    KosyncError.Unauthorized -> AppError.AuthError("Invalid credentials", isInvalidCredentials = true)
    KosyncError.UserExists -> AppError.ApiError(402, "This username is already taken")
    KosyncError.RegistrationClosed -> AppError.ApiError(402, "This server does not accept new accounts")
    is KosyncError.InvalidRequest -> AppError.ApiError(403, "The server refused the request")
    is KosyncError.Unreachable -> AppError.NetworkError(
        throwable = RuntimeException(if (isCertificate) "KOReader sync server certificate not trusted" else "KOReader sync server not reachable${status?.let { " (error $it)" }.orEmpty()}"),
        isConnectivity = !isTimeout,
        isTimeout = isTimeout,
    )
    is KosyncError.ServerError -> AppError.ApiError(status, "The KOReader sync server answered with error $status")
    is KosyncError.BadServer ->
        if (reason == KosyncBadServer.Redirected) AppError.ApiError(status, movedText(location))
        else AppError.ApiError(status, "This address is not a KOReader sync server")
}

/** The text for a server that answered with a redirect: where it moved, when it said. */
internal fun movedText(location: String?): String =
    if (location == null) "The server moved; update the address" else "The server moved to $location; update the address"

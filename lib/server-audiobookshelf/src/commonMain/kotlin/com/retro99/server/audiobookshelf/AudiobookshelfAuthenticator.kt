package com.retro99.server.audiobookshelf

import com.retro99.base.server.ServerAddress
import com.github.michaelbull.result.Err
import com.github.michaelbull.result.Ok
import com.retro99.base.result.AppError
import com.retro99.base.result.AppResult
import com.retro99.network.implementation.probeFailure
import com.retro99.network.implementation.signInError
import com.retro99.network.implementation.signInFailure
import com.retro99.network.implementation.validateServer
import com.retro99.server.api.ServerAuthenticator
import com.retro99.server.api.ServerCredentials
import com.retro99.server.api.ServerProbeOutcome
import com.retro99.server.api.ServerType
import com.retro99.server.api.ServerValidationResult
import com.retro99.server.audiobookshelf.model.AudiobookshelfLoginRequest
import com.retro99.server.audiobookshelf.model.AudiobookshelfLoginResponse
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import org.koin.core.annotation.Factory
import kotlin.coroutines.cancellation.CancellationException

@Factory
class AudiobookshelfAuthenticator(
    private val httpClient: HttpClient,
) : ServerAuthenticator {

    override val serverType: ServerType = ServerType.Audiobookshelf

    override suspend fun login(
        baseUrl: String,
        username: String,
        password: String,
    ): AppResult<ServerCredentials> {
        return try {
            val response = httpClient.post(ServerAddress.serverUrl(baseUrl, "/login")) {
                contentType(ContentType.Application.Json)
                setBody(AudiobookshelfLoginRequest(username, password))
            }

            if (response.status.isSuccess()) {
                val loginResponse = response.body<AudiobookshelfLoginResponse>()
                Ok(
                    ServerCredentials(
                        serverId = "",
                        username = username,
                        accessToken = loginResponse.user.token,
                        refreshToken = null,
                        expiresAt = null,
                        serverInstanceIds = loginResponse.instanceIds(),
                    ),
                )
            } else {
                Err(signInFailure(response.status))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Err(signInError(e))
        }
    }

    override suspend fun refreshToken(
        baseUrl: String,
        refreshToken: String,
    ): AppResult<ServerCredentials> {
        return Err(AppError.AuthError("Token refresh not supported for Audiobookshelf"))
    }

    override suspend fun validateServer(baseUrl: String): AppResult<ServerValidationResult> =
        httpClient.validateServer(ServerAddress.serverUrl(baseUrl, "/ping"), "Audiobookshelf")

    override suspend fun probe(baseUrl: String): ServerProbeOutcome {
        return try {
            val response = httpClient.get(ServerAddress.serverUrl(baseUrl, "/ping"))
            val isAudiobookshelf = response.status.isSuccess() &&
                response.bodyAsText().contains("\"success\"")
            if (isAudiobookshelf) ServerProbeOutcome.Match() else ServerProbeOutcome.Mismatch
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            probeFailure(e)
        }
    }
}

/** Ids in a sign-in answer that only this installation has. */
internal fun AudiobookshelfLoginResponse.instanceIds(): List<String> =
    // Old installations used "root" and "main", shared by all of them; real ids are UUIDs.
    listOfNotNull(user.id, userDefaultLibraryId).filter { it.length >= 32 }


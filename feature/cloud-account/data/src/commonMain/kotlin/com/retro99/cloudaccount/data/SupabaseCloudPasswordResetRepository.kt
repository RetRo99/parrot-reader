package com.retro99.cloudaccount.data

import com.retro99.cloud.implementation.SupabaseClientProvider
import com.retro99.cloudaccount.domain.CloudAccountException
import com.retro99.cloudaccount.domain.CloudPasswordResetRepository
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

// Plain auth requests, not auth.resetPasswordForEmail / updateUser: with the PKCE flow the link
// would work only in the browser that asked for it, and a phone's link opens in a browser. The
// link then brings a recovery token of its own, which sets the password without a sign-in here.
@Single(binds = [CloudPasswordResetRepository::class])
class SupabaseCloudPasswordResetRepository(
    @Provided private val clientProvider: SupabaseClientProvider,
) : CloudPasswordResetRepository {
    override suspend fun requestReset(email: String) {
        if (!clientProvider.isConfigured) throw CloudAccountException.NotConfigured()
        val client = clientProvider.client
        withAuthenticationErrors {
            client.httpClient.request("${client.supabaseHttpUrl}/auth/v1/recover") {
                method = HttpMethod.Post
                parameter("redirect_to", clientProvider.passwordResetUrl)
                contentType(ContentType.Application.Json)
                setBody(buildJsonObject { put("email", email) }.toString())
            }
        }
        // The answer is not read: the same words follow whether or not the address has an account.
    }

    override suspend fun setNewPassword(recoveryToken: String, password: String) {
        if (!clientProvider.isConfigured) throw CloudAccountException.NotConfigured()
        val client = clientProvider.client
        val response = withAuthenticationErrors {
            client.httpClient.request("${client.supabaseHttpUrl}/auth/v1/user") {
                method = HttpMethod.Put
                header(HttpHeaders.Authorization, "Bearer $recoveryToken")
                contentType(ContentType.Application.Json)
                setBody(buildJsonObject { put("password", password) }.toString())
            }
        }
        setNewPasswordFailure(response.status, response.bodyAsText())?.let { throw it }
        // The recovery token must not work twice: end its session (this one only). A failure changes nothing.
        runCatching {
            client.httpClient.request("${client.supabaseHttpUrl}/auth/v1/logout") {
                method = HttpMethod.Post
                parameter("scope", "local")
                header(HttpHeaders.Authorization, "Bearer $recoveryToken")
            }
        }
    }
}

/** What a refused "set the new password" answer means; null when it was accepted. */
internal fun setNewPasswordFailure(status: HttpStatusCode, body: String): Exception? {
    if (status.isSuccess()) return null
    val error = IllegalStateException("Setting the new password failed: $status")
    if (status == HttpStatusCode.Unauthorized || status == HttpStatusCode.Forbidden) return CloudAccountException.RecoveryLinkExpired(error)
    return classifyAuthenticationResponse(authErrorCode(body).orEmpty(), error)
}

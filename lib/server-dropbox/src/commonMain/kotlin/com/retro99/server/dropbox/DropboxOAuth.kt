package com.retro99.server.dropbox

import io.ktor.client.HttpClient
import io.ktor.client.request.forms.FormDataContent
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.URLBuilder
import io.ktor.http.URLProtocol
import io.ktor.http.isSuccess
import io.ktor.http.parameters
import io.ktor.http.path
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import okio.ByteString.Companion.encodeUtf8
import kotlin.io.encoding.Base64
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

class DropboxPkce(val verifier: String, val challenge: String) {
    companion object {
        /** Two random UUIDs in hex: 64 characters, inside the 43 to 128 Dropbox allows. */
        @OptIn(ExperimentalUuidApi::class)
        fun generate(): DropboxPkce {
            val verifier = Uuid.random().toHexString() + Uuid.random().toHexString()
            return DropboxPkce(verifier, challengeFor(verifier))
        }

        fun challengeFor(verifier: String): String =
            Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT)
                .encode(verifier.encodeUtf8().sha256().toByteArray())
    }
}

class DropboxAuthorization(val url: String, val state: String, val verifier: String) {
    override fun toString() = "DropboxAuthorization"
}

class DropboxTokenGrant(
    val accessToken: String,
    val refreshToken: String,
    val expiresInSeconds: Long,
    val accountId: String?,
    /** The token response's space-separated scope list; null when Dropbox sent none. */
    val scope: String? = null,
) {
    /** Whether the write scope was granted; null when the response named no scopes (unknown). */
    val writeGranted: Boolean? get() = scope?.split(' ')?.contains(DropboxOAuth.WRITE_SCOPE)

    override fun toString() = "DropboxTokenGrant"
}

class DropboxAccessToken(val accessToken: String, val expiresInSeconds: Long) {
    override fun toString() = "DropboxAccessToken"
}

/** Sign-in with PKCE and no client secret; plain HTTP, no Dropbox SDK. */
class DropboxOAuth(
    private val config: DropboxConfiguration,
    private val http: HttpClient,
    val redirectUri: String = config.redirectUri,
) {
    @OptIn(ExperimentalUuidApi::class)
    fun beginAuthorization(): DropboxAuthorization {
        requireConfigured()
        val pkce = DropboxPkce.generate()
        val state = Uuid.random().toHexString()
        val url = URLBuilder().apply {
            protocol = URLProtocol.HTTPS
            host = "www.dropbox.com"
            path("oauth2", "authorize")
            parameters.append("client_id", config.appKey)
            parameters.append("response_type", "code")
            parameters.append("code_challenge", pkce.challenge)
            parameters.append("code_challenge_method", "S256")
            parameters.append("token_access_type", "offline")
            parameters.append("scope", SCOPES)
            parameters.append("state", state)
            parameters.append("redirect_uri", redirectUri)
        }.buildString()
        return DropboxAuthorization(url, state, pkce.verifier)
    }

    suspend fun exchangeCode(code: String, verifier: String): DropboxTokenGrant {
        val json = tokenCall(
            "grant_type" to "authorization_code",
            "code" to code,
            "code_verifier" to verifier,
            "client_id" to config.appKey,
            "redirect_uri" to redirectUri,
        )
        return DropboxTokenGrant(
            accessToken = json.string("access_token") ?: throw DropboxException.Http(200, "unreadable"),
            refreshToken = json.string("refresh_token") ?: throw DropboxException.Http(200, "unreadable"),
            expiresInSeconds = json.long("expires_in") ?: 14_400,
            accountId = json.string("account_id"),
            scope = json.string("scope"),
        )
    }

    suspend fun refresh(refreshToken: String): DropboxAccessToken {
        val json = tokenCall(
            "grant_type" to "refresh_token",
            "refresh_token" to refreshToken,
            "client_id" to config.appKey,
        )
        return DropboxAccessToken(
            accessToken = json.string("access_token") ?: throw DropboxException.Http(200, "unreadable"),
            expiresInSeconds = json.long("expires_in") ?: 14_400,
        )
    }

    private fun requireConfigured() {
        if (!config.isConfigured) throw DropboxException.NotConfigured()
    }

    private suspend fun tokenCall(vararg fields: Pair<String, String>): JsonObject {
        requireConfigured()
        val response: HttpResponse = try {
            http.post(TOKEN_URL) {
                setBody(FormDataContent(parameters { fields.forEach { (k, v) -> append(k, v) } }))
            }
        } catch (e: kotlin.coroutines.cancellation.CancellationException) {
            throw e
        } catch (_: Exception) {
            throw DropboxException.Network()
        }
        val body = parseObject(response.bodyAsText())
        if (response.status.isSuccess()) return body ?: throw DropboxException.Http(response.status.value, "unreadable")
        if (body?.string("error") == "invalid_grant") throw DropboxException.ReconnectRequired()
        throw DropboxException.Http(response.status.value)
    }

    companion object {
        const val DEFAULT_REDIRECT_URI = "parrot://dropbox/callback"
        const val WRITE_SCOPE = "files.content.write"
        const val SCOPES = "files.metadata.read files.content.read $WRITE_SCOPE"
        private const val TOKEN_URL = "https://api.dropboxapi.com/oauth2/token"
    }
}

internal fun parseObject(text: String): JsonObject? =
    runCatching { Json.parseToJsonElement(text).jsonObject }.getOrNull()

internal fun JsonObject.string(key: String): String? = (get(key) as? JsonPrimitive)?.contentOrNull

internal fun JsonObject.long(key: String): Long? = (get(key) as? JsonPrimitive)?.longOrNull

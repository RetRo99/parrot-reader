package com.retro99.server.kosync

import com.retro99.base.network.classifyNetworkFailure
import com.retro99.base.server.ServerAddress
import io.ktor.client.HttpClient
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.header
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.content.TextContent
import io.ktor.http.encodeURLPathPart
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.currentCoroutineContext

/**
 * The kosync protocol (KOReader's `kosync.koplugin`, `koreader/koreader-sync-server`), one server.
 *
 * [client] must not install ContentNegotiation: it adds its own `Accept` value, and the server wants exactly
 * [ACCEPT] on every route, even `/healthcheck` (412 otherwise). Bodies are read as text, so the HTML pages
 * proxies and some servers answer with never break parsing.
 */
class KosyncApi(
    client: HttpClient,
    baseUrl: String,
) {
    // Redirects are never followed: Ktor would send x-auth-user and x-auth-key to whatever host Location names.
    private val client = client.config { followRedirects = false }
    private val baseUrl = baseUrl.trim()
    private val lenientJson = Json { ignoreUnknownKeys = true; isLenient = true }

    suspend fun healthcheck(): KosyncResult<Unit> =
        call(HttpMethod.Get, "/healthcheck", null, null) { _, _ -> KosyncResult.Success(Unit) }

    /** Creates the user. [key] is [kosyncKey] of the password. Returns the username the server stored. */
    suspend fun register(username: String, key: String): KosyncResult<String> {
        val body = buildJsonObject {
            put("username", username)
            put("password", key)
        }
        return call(HttpMethod.Post, "/users/create", null, body.toString()) { _, json ->
            KosyncResult.Success(json.string("username") ?: username)
        }
    }

    suspend fun authenticate(auth: KosyncAuth): KosyncResult<Unit> =
        call(HttpMethod.Get, "/users/auth", auth, null) { status, json ->
            // Any other 2xx JSON object is some other service that happens to answer.
            if (json.string("authorized") == "OK") KosyncResult.Success(Unit) else KosyncResult.Failure(KosyncError.BadServer(status, KosyncBadServer.NotKosync))
        }

    /**
     * The stored place, or null when the server holds none (200 `{}`, an empty `progress`, no `percentage`).
     * A 404 is a bad server, never "none": the real server answers 200 `{}`, so a 404 is a proxy or a wrong path,
     * and treating it as empty could let a client push over a place that is really there.
     */
    suspend fun getProgress(auth: KosyncAuth, document: String): KosyncResult<KosyncRemoteProgress?> =
        call(HttpMethod.Get, "/syncs/progress/${document.encodeURLPathPart()}", auth, null) { _, json ->
            KosyncResult.Success(json.toRemoteProgress())
        }

    suspend fun putProgress(auth: KosyncAuth, progress: KosyncPutProgress): KosyncResult<KosyncAck> {
        val body = buildJsonObject {
            put("document", progress.document)
            put("progress", progress.progress)
            put("percentage", progress.percentage)
            put("device", progress.device)
            put("device_id", progress.deviceId)
        }
        return call(HttpMethod.Put, "/syncs/progress", auth, body.toString()) { _, json ->
            KosyncResult.Success(KosyncAck(json.string("document"), json.long("timestamp")))
        }
    }

    private suspend fun <T> call(
        method: HttpMethod,
        path: String,
        auth: KosyncAuth?,
        body: String?,
        onJson: (status: Int, JsonObject) -> KosyncResult<T>,
    ): KosyncResult<T> {
        val guessed = currentCoroutineContext()[KosyncGuessedScheme.Key] != null
        val response = try {
            client.request(ServerAddress.serverUrl(baseUrl, path)) {
                this.method = method
                request(auth, body)
                if (guessed) header(KOSYNC_GUESSED_SCHEME_HEADER, "1")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // A guessed https try also fails TLS on a server that only speaks http, so only a typed https:// address names the certificate.
            val failure = classifyNetworkFailure(e)
            return KosyncResult.Failure(KosyncError.Unreachable(status = null, isTimeout = failure.isTimeout, isCertificate = failure.isCertificateTrust && !guessed))
        }
        val status = response.status.value
        val text = try {
            response.bodyAsText()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ""
        }
        if (status in 300..399) {
            return KosyncResult.Failure(
                KosyncError.BadServer(status, KosyncBadServer.Redirected, response.headers[HttpHeaders.Location]?.takeIf { it.isNotBlank() }),
            )
        }
        val json = parseObject(text)
        val code = json?.long("code")?.toInt()
        val message = json?.string("message")
        return when {
            status in 200..299 -> if (json == null) {
                KosyncResult.Failure(KosyncError.BadServer(status, KosyncBadServer.NotKosync))
            } else {
                onJson(status, json)
            }
            status == 401 -> KosyncResult.Failure(KosyncError.Unauthorized)
            status == 404 -> KosyncResult.Failure(KosyncError.BadServer(status, KosyncBadServer.NotKosync))
            status == 412 -> KosyncResult.Failure(KosyncError.BadServer(status, KosyncBadServer.AcceptRejected))
            status == 402 && code == CODE_USER_EXISTS -> KosyncResult.Failure(KosyncError.UserExists)
            status == 402 && code == CODE_REGISTRATION_DISABLED -> KosyncResult.Failure(KosyncError.RegistrationClosed)
            status == 403 -> KosyncResult.Failure(KosyncError.InvalidRequest(code, message))
            status in GATEWAY_STATUSES || status in 520..529 -> KosyncResult.Failure(KosyncError.Unreachable(status))
            else -> KosyncResult.Failure(KosyncError.ServerError(status, code, message))
        }
    }

    private fun HttpRequestBuilder.request(auth: KosyncAuth?, body: String?) {
        header(HttpHeaders.Accept, ACCEPT)
        if (auth != null) {
            header(AUTH_USER, auth.username)
            header(AUTH_KEY, auth.key)
        }
        if (body != null) setBody(TextContent(body, ContentType.Application.Json))
    }

    private fun parseObject(text: String): JsonObject? {
        if (text.isBlank()) return null
        return try {
            lenientJson.parseToJsonElement(text) as? JsonObject
        } catch (e: Exception) {
            null
        }
    }

    private fun JsonObject.toRemoteProgress(): KosyncRemoteProgress? {
        val progress = string("progress")?.takeIf { it.isNotBlank() } ?: return null
        val percentage = double("percentage") ?: return null
        return KosyncRemoteProgress(
            document = string("document").orEmpty(),
            progress = progress,
            percentage = percentage,
            device = string("device"),
            deviceId = string("device_id"),
            timestamp = long("timestamp"),
        )
    }

    private fun JsonObject.primitive(name: String): JsonPrimitive? = (get(name) as? JsonPrimitive)?.takeIf { it !is JsonNull }
    private fun JsonObject.string(name: String): String? = primitive(name)?.content
    private fun JsonObject.double(name: String): Double? = primitive(name)?.let { it.doubleOrNull ?: it.content.toDoubleOrNull() }
    private fun JsonObject.long(name: String): Long? = primitive(name)?.let { it.longOrNull ?: it.content.toDoubleOrNull()?.toLong() }

    companion object {
        const val ACCEPT = "application/vnd.koreader.v1+json"
        private const val AUTH_USER = "x-auth-user"
        private const val AUTH_KEY = "x-auth-key"
        private const val CODE_USER_EXISTS = 2002
        private const val CODE_REGISTRATION_DISABLED = 2005
        private val GATEWAY_STATUSES = setOf(502, 503, 504)
    }
}

/**
 * Calls made inside this context are the guessed https try of an address typed without a scheme. They carry
 * [KOSYNC_GUESSED_SCHEME_HEADER], which Parrot Connector's page side (connector.mjs GUESS_HEADER) removes before sending: on the
 * web it then does not ask the person about an https address where nothing answers. Elsewhere the server just ignores it.
 */
object KosyncGuessedScheme : AbstractCoroutineContextElement(Key) {
    object Key : CoroutineContext.Key<KosyncGuessedScheme>
}

const val KOSYNC_GUESSED_SCHEME_HEADER = "x-parrot-guessed-scheme"

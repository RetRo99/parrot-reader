package com.retro99.server.dropbox

import io.ktor.client.HttpClient
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.header
import io.ktor.client.request.prepareRequest
import io.ktor.client.request.setBody
import io.ktor.client.request.url
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.URLBuilder
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import io.ktor.utils.io.readAvailable
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Never prints a name or id: the kind is all [toString] shows. */
class DropboxEntry(
    val kind: Kind,
    val id: String?,
    val name: String?,
    val pathLower: String?,
    val rev: String?,
    val size: Long?,
    val contentHash: String?,
) {
    enum class Kind { File, Folder, Deleted }

    override fun toString() = "DropboxEntry($kind)"
}

class DropboxListPage(val entries: List<DropboxEntry>, val cursor: String, val hasMore: Boolean) {
    override fun toString() = "DropboxListPage(${entries.size} entries, hasMore=$hasMore)"
}

class DropboxDownloadResult(
    val status: Int,
    val contentLength: Long?,
    val contentRange: String?,
    val bytesRead: Long,
)

/**
 * Reads (`list_folder`, `list_folder/continue`, GET download) anywhere; writes (upload, delete, create folder)
 * only under [PARROT_ROOT]. Each call goes through [send], which refreshes a 401 once and honours Retry-After.
 */
class DropboxApi(
    private val config: DropboxConfiguration,
    private val tokens: DropboxTokens,
    private val http: HttpClient,
    private val wait: suspend (Long) -> Unit = { delay(it) },
) {
    suspend fun listFolder(path: String, recursive: Boolean = true): DropboxListPage =
        listCall(
            "$API/2/files/list_folder",
            buildJsonObject {
                put("path", path)
                put("recursive", recursive)
                put("include_non_downloadable_files", false)
            }.toString(),
        )

    suspend fun listFolderContinue(cursor: String): DropboxListPage =
        listCall("$API/2/files/list_folder/continue", buildJsonObject { put("cursor", cursor) }.toString())

    /** Streams the file (or the asked bytes) and counts them; nothing is kept. */
    suspend fun download(path: String, firstByte: Long? = null, lastByte: Long? = null): DropboxDownloadResult =
        send(
            configure = {
                method = HttpMethod.Get
                url(downloadUrl(path))
                if (firstByte != null) header(HttpHeaders.Range, "bytes=$firstByte-${lastByte ?: ""}")
            },
            read = { response ->
                // A server that ignores Range answers 200 with the whole file: not the part that was asked for,
                // unless the part is the whole file (from byte 0, no end).
                val wholeFile = firstByte == 0L && lastByte == null
                if (firstByte != null && response.status.value != 206 && !(wholeFile && response.status.value == 200)) throw DropboxException.Http(response.status.value, "range")
                val channel = response.bodyAsChannel()
                val buffer = ByteArray(64 * 1024)
                var total = 0L
                while (true) {
                    val n = channel.readAvailable(buffer)
                    if (n < 0) break
                    total += n
                }
                DropboxDownloadResult(
                    status = response.status.value,
                    contentLength = response.headers[HttpHeaders.ContentLength]?.toLongOrNull(),
                    contentRange = response.headers[HttpHeaders.ContentRange],
                    bytesRead = total,
                )
            },
        )

    /**
     * Streams the whole file into [out] (flushed, not closed) and returns how many bytes it wrote; the caller checks them.
     * Never writes past [maxBytes]: a longer body (declared or streamed) stops with [DropboxException.TooLarge].
     */
    suspend fun downloadInto(path: String, out: okio.BufferedSink, maxBytes: Long = Long.MAX_VALUE): Long =
        send(
            configure = {
                method = HttpMethod.Get
                url(downloadUrl(path))
            },
            read = { response ->
                val declared = response.headers[HttpHeaders.ContentLength]?.toLongOrNull()
                if (declared != null && declared > maxBytes) throw DropboxException.TooLarge()
                val channel = response.bodyAsChannel()
                val buffer = ByteArray(64 * 1024)
                var total = 0L
                while (true) {
                    val n = channel.readAvailable(buffer)
                    if (n < 0) break
                    if (total + n > maxBytes) throw DropboxException.TooLarge()
                    out.write(buffer, 0, n)
                    total += n
                }
                out.flush()
                total
            },
        )

    /**
     * Exactly the bytes [firstByte]..[lastByte] of the file (fewer only when the file ends first), checked against
     * what the server says it sent. A 429 is not waited out: it stops at once with the time Dropbox named, because
     * a cover pass can come back later. A 200 means Range was ignored; its body is not read unless the whole file
     * is what was asked for.
     */
    suspend fun readRange(path: String, firstByte: Long, lastByte: Long): ByteArray =
        send(
            tries = 1,
            configure = {
                method = HttpMethod.Get
                url(downloadUrl(path))
                header(HttpHeaders.Range, "bytes=$firstByte-$lastByte")
            },
            read = { response ->
                val status = response.status.value
                val wanted = lastByte - firstByte + 1
                when (status) {
                    206 -> {
                        val range = parseContentRange(response.headers[HttpHeaders.ContentRange])
                            ?: throw DropboxException.Http(206, "range")
                        val endsAt = if (range.total != null) minOf(lastByte, range.total - 1) else range.last
                        if (range.first != firstByte || range.last > lastByte || range.last != endsAt) {
                            throw DropboxException.Http(206, "range")
                        }
                        val expected = range.last - range.first + 1
                        response.bodyUpTo(expected).also { if (it.size.toLong() != expected) throw DropboxException.Http(206, "range") }
                    }
                    200 -> {
                        val length = response.headers[HttpHeaders.ContentLength]?.toLongOrNull()
                        if (firstByte != 0L || length == null || length > wanted) throw DropboxException.RangeUnsupported()
                        response.bodyUpTo(length).also { if (it.size.toLong() != length) throw DropboxException.Http(200, "range") }
                    }
                    else -> throw DropboxException.Http(status)
                }
            },
        )

    private class ContentRange(val first: Long, val last: Long, val total: Long?)

    private fun parseContentRange(value: String?): ContentRange? {
        val match = Regex("""bytes (\d+)-(\d+)/(\d+|\*)""").matchEntire(value?.trim().orEmpty()) ?: return null
        val (first, last, total) = match.destructured
        return ContentRange(first.toLong(), last.toLong(), total.toLongOrNull())
    }

    /** At most [expected] + 1 bytes of the body, so a body longer than it should be shows as such. */
    private suspend fun HttpResponse.bodyUpTo(expected: Long): ByteArray {
        val channel = bodyAsChannel()
        val buffer = ByteArray(expected.toInt() + 1)
        var n = 0
        while (n < buffer.size) {
            val read = channel.readAvailable(buffer, n, buffer.size - n)
            if (read < 0) break
            n += read
        }
        return buffer.copyOf(n)
    }

    /** Ends this sign-in at Dropbox: the access token, its refresh token and every token made from it. */
    suspend fun revokeToken() = send(
        configure = {
            method = HttpMethod.Post
            url("$API/2/auth/token/revoke") // no arguments: no body and no content type
        },
        read = { },
        tries = 1,
    )

    /** Creates [path]; a folder that already exists is success. Only under [PARROT_ROOT]. Callers must go through DropboxLibraries.writing so missing_scope is recorded. */
    suspend fun createFolder(path: String) {
        requireParrotPath(path)
        try {
            send(
                configure = {
                    method = HttpMethod.Post
                    url("$API/2/files/create_folder_v2")
                    contentType(ContentType.Application.Json)
                    setBody(buildJsonObject { put("path", path); put("autorename", false) }.toString())
                },
                read = { },
            )
        } catch (e: DropboxException.WriteConflict) {
            if (e.with != "folder") throw e
        }
    }

    /** One `files/upload` call that replaces any file at [path]; up to [maxBytes] (Dropbox allows 150 MB). Callers must go through DropboxLibraries.writing so missing_scope is recorded. */
    suspend fun upload(path: String, bytes: ByteArray, maxBytes: Long = MAX_UPLOAD_BYTES) {
        requireParrotPath(path)
        if (bytes.size > uploadLimit(maxBytes)) throw DropboxException.TooLarge()
        val arg = buildJsonObject { put("path", path); put("mode", "overwrite"); put("autorename", false); put("mute", true) }.toString().let(::asciiJson)
        send(
            configure = {
                method = HttpMethod.Post
                url("https://content.dropboxapi.com/2/files/upload")
                header("Dropbox-API-Arg", arg)
                contentType(ContentType.Application.OctetStream)
                setBody(bytes)
            },
            read = { },
        )
    }

    /** Deletes [path]. Callers must go through DropboxLibraries.writing so missing_scope is recorded. */
    suspend fun delete(path: String) {
        requireParrotPath(path)
        send(
            configure = {
                method = HttpMethod.Post
                url("$API/2/files/delete_v2")
                contentType(ContentType.Application.Json)
                setBody(buildJsonObject { put("path", path) }.toString())
            },
            read = { },
        )
    }

    private suspend fun listCall(address: String, body: String): DropboxListPage =
        send(
            configure = {
                method = HttpMethod.Post
                url(address)
                contentType(ContentType.Application.Json)
                setBody(body)
            },
            read = { response ->
                val status = response.status.value
                val json = parseObject(response.bodyAsText()) ?: throw DropboxException.Http(status, "unreadable")
                DropboxListPage(
                    entries = (json["entries"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.toEntry() },
                    cursor = json.string("cursor") ?: throw DropboxException.Http(status, "unreadable"),
                    hasMore = (json["has_more"] as? JsonPrimitive)?.booleanOrNull ?: false,
                )
            },
        )

    private suspend fun <T> send(
        configure: HttpRequestBuilder.() -> Unit,
        read: suspend (HttpResponse) -> T,
        tries: Int = MAX_TRIES,
    ): T {
        if (!config.isConfigured) throw DropboxException.NotConfigured()
        var refreshed = false
        var throttled = 0
        while (true) {
            val token = tokens.accessToken()
            val outcome = try {
                http.prepareRequest {
                    configure()
                    header(HttpHeaders.Authorization, "Bearer $token")
                }.execute { response ->
                    if (response.status.isSuccess()) Result.success(read(response)) else Result.failure(failureOf(response))
                }
            } catch (e: kotlin.coroutines.cancellation.CancellationException) {
                throw e
            } catch (e: DropboxException) {
                throw e
            } catch (_: Exception) {
                // Engine errors can carry the request URL, which holds the file id.
                throw DropboxException.Network()
            }
            val error = outcome.exceptionOrNull() ?: return outcome.getOrThrow()
            when {
                error is Unauthorized && !refreshed -> {
                    refreshed = true
                    tokens.invalidate()
                }
                error is Unauthorized -> throw DropboxException.ReconnectRequired()
                error is Throttled && ++throttled < tries -> wait(error.waitMs)
                error is Throttled -> throw DropboxException.RateLimited(error.waitMs)
                else -> throw error
            }
        }
    }

    private class Unauthorized : Exception()
    private class Throttled(val waitMs: Long) : Exception()

    private suspend fun failureOf(response: HttpResponse): Exception = when (val status = response.status.value) {
        401, 403 -> {
            val missing = (parseObject(response.bodyAsText())?.get("error") as? JsonObject)?.string(".tag") == "missing_scope"
            when {
                missing -> DropboxException.MissingScope()
                status == 401 -> Unauthorized()
                else -> DropboxException.Forbidden()
            }
        }
        429 -> Throttled((response.headers[HttpHeaders.RetryAfter]?.toLongOrNull() ?: 1).coerceIn(0, 60) * 1000)
        409 -> {
            val error = parseObject(response.bodyAsText())?.get("error") as? JsonObject
            val tag = error?.string(".tag")
            when (tag) {
                "reset" -> DropboxException.CursorReset()
                "path", "path_lookup", "path_write" -> writeFailure(error)
                else -> DropboxException.Http(409, tag?.takeIf { it in KNOWN_TAGS })
            }
        }
        else -> DropboxException.Http(status)
    }

    /** The write error sits under `reason` (upload), `path` (folder) or `path_write` / `path_lookup` (delete). */
    private fun writeFailure(error: JsonObject): Exception {
        val inner = listOf("reason", "path", "path_write", "path_lookup").firstNotNullOfOrNull { error[it] as? JsonObject }
        return when (inner?.string(".tag")) {
            "insufficient_space" -> DropboxException.InsufficientSpace()
            "conflict" -> DropboxException.WriteConflict(((inner["conflict"] as? JsonObject)?.string(".tag")))
            else -> DropboxException.PathNotFound()
        }
    }

    companion object {
        /** The only place Parrot writes in a user's Dropbox. */
        const val PARROT_ROOT = "/parrot/prepared audio"
        const val MAX_UPLOAD_BYTES = 150L * 1024 * 1024

        /** Refuses any write path outside [PARROT_ROOT] (any case; no `.`, `..` or empty parts; no `id:` paths). */
        /** A caller may lower the upload limit, never raise it above Dropbox's 150 MB. */
        internal fun uploadLimit(requested: Long): Long = minOf(requested, MAX_UPLOAD_BYTES)

        /** JSON with every non-ASCII char as \uXXXX: HTTP headers are ASCII, and Dropbox-API-Arg requires it. */
        internal fun asciiJson(json: String): String = buildString {
            for (c in json) if (c.code < 128) append(c) else append("\\u").append(c.code.toString(16).padStart(4, '0'))
        }

        internal fun requireParrotPath(path: String) {
            val lower = path.lowercase()
            val inside = lower == PARROT_ROOT || lower.startsWith("$PARROT_ROOT/")
            val parts = lower.removePrefix("/").split('/')
            if (!inside || parts.any { it.isEmpty() || it == "." || it == ".." }) throw DropboxException.OutsidePrefix()
        }

        private const val API = "https://api.dropboxapi.com"
        private const val MAX_TRIES = 5
        private val KNOWN_TAGS = setOf("unsupported_file", "other")

        /** GET with the argument in the URL, so the existing streaming downloader can use it as is. */
        fun downloadUrl(path: String): String =
            URLBuilder("https://content.dropboxapi.com/2/files/download").apply {
                parameters.append("arg", buildJsonObject { put("path", path) }.toString())
            }.buildString()
    }
}

private fun JsonObject.toEntry(): DropboxEntry? {
    val kind = when (string(".tag")) {
        "file" -> DropboxEntry.Kind.File
        "folder" -> DropboxEntry.Kind.Folder
        "deleted" -> DropboxEntry.Kind.Deleted
        else -> return null
    }
    return DropboxEntry(kind, string("id"), string("name"), string("path_lower"), string("rev"), long("size"), string("content_hash"))
}

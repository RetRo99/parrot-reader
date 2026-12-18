package com.retro99.server.audiobookshelf

import com.github.michaelbull.result.Ok
import com.github.michaelbull.result.andThen
import com.github.michaelbull.result.fold
import com.github.michaelbull.result.map
import com.retro99.base.result.CompletableResult
import com.retro99.server.api.DetailsEditPermission
import com.retro99.server.api.ServerBookDetailsEdit
import com.retro99.server.api.ServerNetworkClient
import io.ktor.client.request.forms.formData
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import retro99.network.api.get
import retro99.network.api.multipart
import retro99.network.api.patch

@Serializable
internal data class AudiobookshelfMeResponse(
    val type: String? = null,
    val permissions: JsonObject? = null,
)

/** ABS's `canUpdate` (`models/User.js`): root and admin, or the `update` permission. */
internal suspend fun ServerNetworkClient.audiobookshelfEditPermission(): DetailsEditPermission =
    get<AudiobookshelfMeResponse>("/api/me").fold(
        success = { me ->
            when {
                me.type == "root" || me.type == "admin" -> DetailsEditPermission.Allowed
                me.permissions.flag("update") == true -> DetailsEditPermission.Allowed
                me.permissions.flag("update") == false -> DetailsEditPermission.Missing
                else -> DetailsEditPermission.Unknown
            }
        },
        failure = { DetailsEditPermission.Unknown },
    )

/**
 * The cover first (`POST /api/items/{id}/cover`, needs `canUpload`), then the text
 * (`PATCH /api/items/{id}/media`, `canUpdate`): a refused cover leaves the book unchanged.
 */
internal suspend fun ServerNetworkClient.saveAudiobookshelfDetails(
    itemId: String,
    edit: ServerBookDetailsEdit,
): CompletableResult {
    val cover = edit.cover?.let { cover ->
        val parts = formData {
            append("cover", cover.bytes, Headers.build {
                append(HttpHeaders.ContentType, cover.mediaType)
                append(HttpHeaders.ContentDisposition, "filename=\"cover.${cover.mediaType.substringAfter('/')}\"")
            })
        }
        multipart<Unit>(HttpMethod.Post, "/api/items/$itemId/cover", parts)
    } ?: Ok(Unit)
    val metadata = audiobookshelfMetadata(edit)
    return cover.andThen {
        if (metadata.isEmpty()) Ok(Unit)
        // As text: the client's JSON negotiation can't pick a serializer for a JsonObject passed as Any.
        else patch<Unit>("/api/items/$itemId/media", buildJsonObject { put("metadata", metadata) }.toString()).map { }
    }
}

/** Only what changed: a missing key leaves ABS's value as it is. */
internal fun audiobookshelfMetadata(edit: ServerBookDetailsEdit): JsonObject = buildJsonObject {
    edit.title?.let { put("title", it) }
    edit.authors?.let { authors -> putJsonArray("authors") { authors.forEach { add(buildJsonObject { put("name", it) }) } } }
    edit.series?.let { series ->
        put("series", buildJsonArray {
            series.forEach { s ->
                add(buildJsonObject {
                    put("name", s.name)
                    // ABS keeps the sequence as text: "2", "2.5".
                    put("sequence", s.sequence?.let { JsonPrimitive(sequenceText(it)) } ?: JsonNull)
                })
            }
        })
    }
    edit.description?.let { put("description", if (it.isEmpty()) JsonNull else JsonPrimitive(it)) }
}

private fun sequenceText(sequence: Float): String =
    if (sequence == sequence.toLong().toFloat()) sequence.toLong().toString() else sequence.toString()

private fun JsonObject?.flag(key: String): Boolean? = this?.get(key)?.let { runCatching { it.jsonPrimitive.booleanOrNull }.getOrNull() }

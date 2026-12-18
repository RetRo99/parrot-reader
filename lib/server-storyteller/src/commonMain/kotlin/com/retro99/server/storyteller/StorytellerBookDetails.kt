package com.retro99.server.storyteller

import com.github.michaelbull.result.fold
import com.github.michaelbull.result.map
import com.retro99.base.result.CompletableResult
import com.retro99.server.api.DetailsEditPermission
import com.retro99.server.api.ServerBook
import com.retro99.server.api.ServerBookDetailsEdit
import com.retro99.server.api.ServerNetworkClient
import io.ktor.client.request.forms.formData
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import retro99.network.api.get
import retro99.network.api.multipart

@Serializable
internal data class StorytellerUserPermissionsResponse(val permissions: JsonObject? = null)

/** `bookUpdate` from `GET /api/v2/user`; Unknown when the server can't be asked. */
internal suspend fun ServerNetworkClient.storytellerEditPermission(): DetailsEditPermission =
    storytellerPermission("bookUpdate")

/** [flag] (`bookUpdate`, `bookCreate`) from `GET /api/v2/user`; Unknown when the server can't be asked. */
internal suspend fun ServerNetworkClient.storytellerPermission(flag: String): DetailsEditPermission =
    get<StorytellerUserPermissionsResponse>("/api/v2/user").fold(
        success = { user ->
            when (user.permissions.flag(flag)) {
                true -> DetailsEditPermission.Allowed
                false -> DetailsEditPermission.Missing
                null -> DetailsEditPermission.Unknown
            }
        },
        failure = { DetailsEditPermission.Unknown },
    )

/**
 * `PUT /api/v2/books/{uuid}` (web-v2.14.23 `app/api/v2/books/[bookId]/route.ts:42`): `fields` names
 * each change, values are JSON. Authors go in as `creators`, which replaces every creator, so the
 * book's narrators ([cached]) are sent again. Storyteller then rewrites the book's files.
 */
internal suspend fun ServerNetworkClient.saveStorytellerDetails(
    uuid: String,
    edit: ServerBookDetailsEdit,
    cached: ServerBook?,
): CompletableResult {
    val parts = formData {
        edit.title?.let { append("fields", "title"); append("title", Json.encodeToString(it)) }
        edit.description?.let {
            append("fields", "description")
            append("description", if (it.isEmpty()) "null" else Json.encodeToString(it))
        }
        edit.authors?.let { authors ->
            listOf("creators", "authors", "narrators").forEach { append("fields", it) }
            authors.forEach { append("authors", Json.encodeToString(it)) }
            cached?.narrators.orEmpty().forEach { append("narrators", Json.encodeToString(it)) }
        }
        edit.series?.let { series ->
            append("fields", "series")
            series.forEachIndexed { index, s ->
                append("series", buildJsonObject {
                    put("name", s.name)
                    put("featured", index == 0)
                    put("position", s.sequence?.let { JsonPrimitive(it) } ?: JsonNull)
                }.toString())
            }
        }
        edit.cover?.let { cover ->
            val headers = Headers.build {
                append(HttpHeaders.ContentType, cover.mediaType)
                append(HttpHeaders.ContentDisposition, "filename=\"cover.${cover.mediaType.substringAfter('/')}\"")
            }
            // A book whose formats aren't known gets both covers.
            val text = cached == null || cached.hasEbook || cached.hasReadaloud
            val audio = cached == null || cached.hasAudiobook
            if (text) append("textCover", cover.bytes, headers)
            if (audio) append("audioCover", cover.bytes, headers)
        }
    }
    return multipart<Unit>(HttpMethod.Put, "/api/v2/books/$uuid", parts).map { }
}

private fun JsonObject?.flag(key: String): Boolean? = this?.get(key)?.let { runCatching { it.jsonPrimitive.booleanOrNull }.getOrNull() }

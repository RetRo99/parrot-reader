package com.retro99.books.data.model

import com.retro99.database.api.library.LibraryBookEntity
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

/** Encodes the `library_book` outbox payload that Parrot Cloud's push RPC reads. */
internal object LibraryBookJsonCodec {
    private val json = Json {
        encodeDefaults = true
    }

    fun encode(book: LibraryBookEntity, format: String?, revive: Boolean? = null): String {
        val encoded = json.encodeToString(
            LibraryBookPayload(
                libraryBookId = book.libraryBookId,
                title = book.title,
                author = book.author,
                format = format,
                sourceContentHash = book.sourceContentHash,
                sourceContentHashAlgorithm = book.sourceContentHashAlgorithm,
                metadataJson = book.metadataJson,
                remoteRevision = book.remoteRevision,
            ),
        )
        if (revive == null) return encoded
        val payload = json.parseToJsonElement(encoded).jsonObject
        return JsonObject(payload + ("revive" to JsonPrimitive(revive))).toString()
    }

    /** A picked import or a deliberate re-add can revive a deleted cloud book. */
    fun encodeRevival(book: LibraryBookEntity, format: String?): String = encode(book, format, revive = true)
}

@Serializable
private data class LibraryBookPayload(
    @SerialName("library_book_id")
    val libraryBookId: String,
    val title: String,
    val author: String?,
    val format: String?,
    @SerialName("source_content_hash")
    val sourceContentHash: String?,
    @SerialName("source_content_hash_algorithm")
    val sourceContentHashAlgorithm: String?,
    @SerialName("metadata_json")
    val metadataJson: String?,
    @SerialName("remote_revision")
    val remoteRevision: Long?,
)

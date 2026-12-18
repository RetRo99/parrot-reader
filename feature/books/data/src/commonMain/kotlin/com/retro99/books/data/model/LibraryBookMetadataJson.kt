package com.retro99.books.data.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** Reads and writes `library_books.metadata_json`: details of a book beyond its columns. */
internal object LibraryBookMetadataJson {
    private val json = Json {
        ignoreUnknownKeys = true
    }

    /** Null when there is nothing to store. */
    fun encode(
        isbn: String?,
        narrator: String? = null,
        series: String? = null,
        seriesPart: String? = null,
    ): String? =
        if (isbn == null && narrator == null && series == null && seriesPart == null) {
            null
        } else {
            json.encodeToString(LibraryBookMetadata(isbn = isbn, narrator = narrator, series = series, seriesPart = seriesPart))
        }

    fun isbn(metadataJson: String?): String? = read(metadataJson).isbn

    fun narrator(metadataJson: String?): String? = read(metadataJson).narrator

    fun series(metadataJson: String?): String? = read(metadataJson).series

    fun seriesPart(metadataJson: String?): String? = read(metadataJson).seriesPart

    private fun read(metadataJson: String?): LibraryBookMetadata {
        if (metadataJson.isNullOrBlank()) return LibraryBookMetadata()
        return try {
            json.decodeFromString<LibraryBookMetadata>(metadataJson)
        } catch (_: SerializationException) {
            LibraryBookMetadata()
        } catch (_: IllegalArgumentException) {
            LibraryBookMetadata()
        }
    }
}

@Serializable
private data class LibraryBookMetadata(
    val isbn: String? = null,
    val narrator: String? = null,
    val series: String? = null,
    val seriesPart: String? = null,
)

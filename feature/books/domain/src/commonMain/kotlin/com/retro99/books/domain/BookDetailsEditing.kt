package com.retro99.books.domain

import com.retro99.server.api.DetailsEditPermission
import com.retro99.server.api.ServerType

/** The Edit details form's text fields, as typed (WP6). Authors are one comma-separated field. */
data class BookDetailsFields(
    val title: String = "",
    val authors: String = "",
    val seriesName: String = "",
    val seriesNumber: String = "",
    val description: String = "",
) {
    fun trimmed() = BookDetailsFields(title.trim(), authors.trim(), seriesName.trim(), seriesNumber.trim(), description.trim())
}

enum class BookDetailsField { Title, Authors, SeriesName, SeriesNumber, Description }

enum class BookDetailsError { AddTitle, UseNumber, AddSeriesName, ShortenDescription }

/** What the reader changed: null keeps the book's own value, "" clears it. */
data class BookDetailsOverride(
    val title: String? = null,
    val authors: String? = null,
    val seriesName: String? = null,
    val seriesNumber: String? = null,
    val description: String? = null,
)

class PickedCover(val bytes: ByteArray, val mediaType: String)

/** The cover on Save: as it was, the book's own, or a picked image. */
sealed interface CoverEdit {
    data object Keep : CoverEdit
    data object Original : CoverEdit
    class Picked(val cover: PickedCover) : CoverEdit
}

data class StoredBookOverride(val details: BookDetailsOverride, val hasCover: Boolean)

/** The reader's edits to book details, in this profile; synced through Parrot Cloud by copy key when signed in. */
interface BookOverridesRepository {
    suspend fun get(serverId: String, bookUuid: String): StoredBookOverride?
    suspend fun save(serverId: String, bookUuid: String, override: BookDetailsOverride, cover: CoverEdit)
    suspend fun reset(serverId: String, bookUuid: String)
}

/** Why a server didn't take an edit: "Not saved to <server>". */
enum class ServerSaveFailure { Offline, Refused }

/** Storyteller and Audiobookshelf books: Edit details writes to the server, not to this device. */
fun ServerType?.savesDetailsToServer(): Boolean = this == ServerType.Storyteller || this == ServerType.Audiobookshelf

/** Edits of server books, written to the server (R5). Library and Parrot Cloud books keep [BookOverridesRepository]. */
interface ServerBookDetailsRepository {
    suspend fun permission(serverId: String): DetailsEditPermission

    /**
     * Writes what [edited] changes from [original] (the server's own details) and the [cover], then
     * drops this device's old edit of the book and refreshes it from the server. Null when saved.
     */
    suspend fun save(
        serverId: String,
        bookUuid: String,
        original: BookDetailsFields,
        edited: BookDetailsFields,
        cover: CoverEdit,
    ): ServerSaveFailure?

    /** Sends this device's old edit of the book to the server, then removes it. Null when sent. */
    suspend fun sendDeviceEdits(serverId: String, bookUuid: String): ServerSaveFailure?

    /** "Send your edits" is offered once per book: "Not now" is final. */
    fun isSendOfferDeclined(serverId: String, bookUuid: String): Boolean
    fun declineSendOffer(serverId: String, bookUuid: String)
}

const val DESCRIPTION_MAX_LENGTH = 4_000
const val COVER_MAX_BYTES = 10 * 1024 * 1024

// Up to 4 digits and one decimal: 2, 2.5, 02.
private val seriesNumber = Regex("""\d{1,4}(\.\d)?""")

/** Each field's first problem, checked on Save and when a field loses focus. */
fun validateBookDetails(fields: BookDetailsFields): Map<BookDetailsField, BookDetailsError> {
    val f = fields.trimmed()
    return buildMap {
        if (f.title.isEmpty()) put(BookDetailsField.Title, BookDetailsError.AddTitle)
        if (f.seriesNumber.isNotEmpty() && f.seriesName.isEmpty()) put(BookDetailsField.SeriesName, BookDetailsError.AddSeriesName)
        if (f.seriesNumber.isNotEmpty() && !seriesNumber.matches(f.seriesNumber)) put(BookDetailsField.SeriesNumber, BookDetailsError.UseNumber)
        if (fields.description.length > DESCRIPTION_MAX_LENGTH) put(BookDetailsField.Description, BookDetailsError.ShortenDescription)
    }
}

/**
 * The override that makes [original] (the book's own details) read as [edited]. A field equal to
 * the book's own is not overridden; series name and number go together.
 */
fun bookDetailsOverride(original: BookDetailsFields, edited: BookDetailsFields): BookDetailsOverride {
    val o = original.trimmed()
    val e = edited.trimmed()
    val seriesChanged = o.seriesName != e.seriesName || o.seriesNumber != e.seriesNumber
    return BookDetailsOverride(
        title = e.title.takeIf { it != o.title },
        authors = e.authors.takeIf { it != o.authors },
        seriesName = e.seriesName.takeIf { seriesChanged },
        seriesNumber = e.seriesNumber.takeIf { seriesChanged },
        description = e.description.takeIf { it != o.description },
    )
}

/** A series position as the form shows it: 2.0 is "2", 2.5 is "2.5". */
fun formatSeriesNumber(position: Double?): String = when {
    position == null -> ""
    position == position.toLong().toDouble() -> position.toLong().toString()
    else -> position.toString()
}

/** The media type of a usable cover image (JPEG, PNG or WebP, at most 10 MB), or null. */
fun coverImageType(bytes: ByteArray): String? {
    if (bytes.isEmpty() || bytes.size > COVER_MAX_BYTES) return null
    fun at(i: Int) = bytes.getOrNull(i)?.toInt()?.and(0xFF)
    fun ascii(from: Int, text: String) = text.indices.all { at(from + it) == text[it].code }
    return when {
        at(0) == 0xFF && at(1) == 0xD8 && at(2) == 0xFF -> "image/jpeg"
        at(0) == 0x89 && ascii(1, "PNG") -> "image/png"
        ascii(0, "RIFF") && ascii(8, "WEBP") -> "image/webp"
        else -> null
    }
}

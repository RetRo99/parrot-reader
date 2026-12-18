package com.retro99.server.api

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * The local `reading_position` outbox payload of a Dropbox book. Its required [bookKey] is what
 * tells it from a library book's payloads ([LocalReadingPositionMutation] and Parrot Cloud's own
 * form): none of those has that key, so each decoder rejects the other kinds' rows.
 * Field names are stored in queued rows: never rename them. [dismissedRemotePosition] is the
 * place the person turned down (read raw by the conflict prompt); it is never sent anywhere.
 */
@Serializable
data class DropboxReadingPositionMutation(
    @SerialName("book_key")
    val bookKey: String,
    val position: ServerPosition,
    val sourceDevice: SourceDeviceIdentity? = null,
    val dismissedRemotePosition: ServerPosition? = null,
)

private val BOOK_KEY = Regex("^[0-9a-f]{32}$")

/**
 * Whether this is a Dropbox book id: 32 lowercase hex, the form Parrot Cloud stores as `book_key`.
 * Library book ids are hyphenated UUIDs and Storyteller and Audiobookshelf ids are not this form.
 */
fun String.isBookKey(): Boolean = BOOK_KEY.matches(this)

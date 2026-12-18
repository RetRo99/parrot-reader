package com.retro99.books.domain

import com.retro99.books.domain.model.BookType

/**
 * A server book's file in the reader's download cache: one file, or an audiobook's folder with its
 * track names in play order and, when the download record says, how many tracks it should hold.
 */
data class ServerDownload(
    val path: String,
    val trackNames: List<String> = emptyList(),
    val expectedTracks: Int? = null,
)

/** Where the reader keeps a server book's downloads (Android and iPhone: `ebooks/`; web: the browser's book store). */
interface ServerDownloadFiles {
    /** [downloadRecord] is the server's download path the book's row holds (media_files.filepath), when known. */
    fun downloaded(bookUuid: String, type: BookType, downloadRecord: String? = null): ServerDownload?

    /** Deletes the book's download of [type] from the reader cache, unfinished leftovers included; false when something stayed. */
    fun delete(bookUuid: String, type: BookType): Boolean = true

    /** Deletes the audio prepared for the book (read aloud), as deleting a download does. */
    suspend fun deletePreparedAudio(bookUuid: String) {}
}

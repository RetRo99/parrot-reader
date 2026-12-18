package com.retro99.server.api

import com.github.michaelbull.result.Err
import com.retro99.base.result.AppError
import com.retro99.base.result.AppResult
import com.retro99.base.result.CompletableResult
import kotlinx.coroutines.flow.Flow

/**
 * Server-aware books repository interface.
 * Extends the base repository pattern with server context.
 */
interface ServerBooksRepository {
    /**
     * The server ID this repository is associated with.
     */
    val serverId: String

    /** True when [getBooks] answers from a cache on this device, so Continue reading can list its books offline. */
    val answersFromCache: Boolean get() = false

    /**
     * Get all books from this server.
     */
    fun getBooks(): Flow<AppResult<List<ServerBook>>>

    /**
     * Get a specific book by UUID.
     */
    fun getBook(uuid: String): Flow<AppResult<ServerBook>>

    /**
     * The server's own answer for the book, never a cached copy: the book, `ApiError(404)` when the
     * server has no such book, another error when it could not be asked.
     */
    suspend fun fetchBookFromServer(uuid: String): AppResult<ServerBook> =
        Err(AppError.UnknownError(UnsupportedOperationException("This server's books can't be asked one by one")))

    /**
     * Save a book to this server.
     */
    suspend fun saveBook(book: ServerBook): CompletableResult

    /**
     * Search for books on this server.
     */
    suspend fun searchBooks(query: String): AppResult<List<ServerBook>>

    /** Whether this account may change book details on the server; null when the server has no such API. */
    suspend fun detailsEditPermission(): DetailsEditPermission? = null

    /** Writes [edit] to the book on the server (R5). */
    suspend fun saveDetails(uuid: String, edit: ServerBookDetailsEdit): CompletableResult =
        Err(AppError.UnknownError(UnsupportedOperationException("This server's book details can't be changed")))
}

enum class DetailsEditPermission { Allowed, Missing, Unknown }

/** Book details to write to a server. Null leaves a value as it is; an empty description clears it. */
data class ServerBookDetailsEdit(
    val title: String? = null,
    val authors: List<String>? = null,
    val series: List<ServerBookSeries>? = null,
    val description: String? = null,
    val cover: ServerCoverUpload? = null,
)

class ServerCoverUpload(val bytes: ByteArray, val mediaType: String)

/**
 * A book associated with a specific server.
 * This is a lightweight wrapper that includes server context.
 */
data class ServerBook(
    val uuid: String,
    val serverId: String,
    val title: String,
    val description: String?,
    val coverUrl: String?,
    val authors: List<String>,
    val narrators: List<String>,
    val series: List<ServerBookSeries>,
    val tags: List<String>,
    val hasEbook: Boolean,
    val hasAudiobook: Boolean,
    val hasReadaloud: Boolean,
    // File paths (nullable - Storyteller has paths for each media type, local books have one)
    val ebookFilepath: String? = null,
    val audiobookFilepath: String? = null,
    val readaloudFilepath: String? = null,
    // File sizes (optional)
    val ebookFileSize: Long? = null,
    val audiobookFileSize: Long? = null,
    val readaloudFileSize: Long? = null,
    /**
     * The ebook file's format as the server names it ('pdf', 'cbz', 'mobi', ...), when it is not
     * an EPUB. Null means EPUB (Storyteller, OPDS) or not reported.
     */
    val ebookKind: String? = null,
    // Timestamps
    val createdAt: String? = null,
    val lastOpenedAt: String? = null,
    val publicationDate: String? = null,
    // Local book flag
    val isLocal: Boolean = false,
    val serverType: ServerType? = null,
    val libraryBookId: String? = null,
    val contentHash: String? = null,
    val contentHashAlgorithm: String? = null,
    val remoteFileAvailability: RemoteFileAvailability = RemoteFileAvailability.None,
    val remoteRevision: Long? = null,
    val mediaResources: List<MediaResource> = emptyList(),
    // Used to suggest that books on different sources are the same book.
    val language: String? = null,
    val isbn: String? = null,
    val asin: String? = null,
    /** The length of the audiobook, when the server reports it (Audiobookshelf). */
    val audioDurationMs: Long? = null,
    /**
     * Each audio file's length, in the order of [audiobookFilepath]'s files, when the server
     * reports them (Audiobookshelf). Null when any length is unknown.
     */
    val audioTrackDurationsMs: List<Long>? = null,
    /** The server's chapters on the book's timeline, when it lists them (Audiobookshelf); not kept in the database. */
    val audioChapters: List<com.retro99.server.api.audio.AudioChapter> = emptyList(),
    val rating: Float? = null,
    val readaloudStatus: String? = null,
    val readaloudStage: String? = null,
    val readaloudStageProgress: Double? = null,
    /** The server lists the book but its files are gone from the server's disk (Audiobookshelf `isMissing`). */
    val missingOnServer: Boolean = false,
)

enum class RemoteFileAvailability {
    None,
    Available,
    UploadPending,
    Uploading,
    UploadFailed,
    Deleting,
    ;

    companion object {
        /** Maps a Parrot Cloud file status (`cloud_book_file_state.status`). */
        fun fromFileStatus(status: String): RemoteFileAvailability = when (status) {
            "available" -> Available
            "upload_pending" -> UploadPending
            "uploading" -> Uploading
            "upload_failed" -> UploadFailed
            "deleting" -> Deleting
            else -> None
        }
    }
}

data class ServerBookSeries(
    val id: String?,
    val name: String,
    val sequence: Float?,
)

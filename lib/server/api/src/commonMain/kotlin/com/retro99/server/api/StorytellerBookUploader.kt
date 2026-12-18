package com.retro99.server.api

/**
 * Sends book files to a Storyteller server: tus at `/api/v2/books/upload`, one upload per file,
 * under a book uuid the caller chooses. Never reads a whole file into memory.
 */
interface StorytellerBookUploader {
    /**
     * Uploads [file] for [bookUuid]. A [resumeUrl] the server still has goes on from the server's
     * offset; otherwise a new upload starts. [onSession] gets the upload's address as soon as it
     * exists: [resumeUrl] itself only after the server confirmed it still has that upload, a new
     * address after a 404 or 410. [onProgress] gets the bytes the server has after each chunk.
     * Null when the server has it all.
     */
    suspend fun upload(
        serverId: String,
        bookUuid: String,
        file: StorytellerUploadFile,
        resumeUrl: String?,
        onSession: suspend (uploadUrl: String) -> Unit,
        onProgress: suspend (uploadedBytes: Long) -> Unit,
    ): StorytellerUploadFailure?

    /**
     * Whether an upload of [file] the server confirmed [uploadedBytes] of had sent every byte: what
     * is left fits in one request, so only the last one went unanswered. False when nothing was
     * confirmed (null).
     */
    suspend fun sentEveryByte(file: StorytellerUploadFile, uploadedBytes: Long?): Boolean

    /** Deletes an unfinished upload on the server. Best effort. */
    suspend fun cancel(serverId: String, uploadUrl: String)

    /** Sets the book's title and authors (`PUT /api/v2/books/{uuid}`): audio files carry none. */
    suspend fun saveDetails(serverId: String, bookUuid: String, title: String, authors: List<String>): StorytellerUploadFailure?

    /** Whether the account may add books (`bookCreate`); Unknown when the server can't be asked. */
    suspend fun addPermission(serverId: String): DetailsEditPermission = DetailsEditPermission.Unknown
}

/**
 * @param name the file name Storyteller gets; for audio its extension is taken from the file's bytes
 * @param mediaType `ebook`, `readaloud` or `audiobook`
 * @param totalAudioFiles how many audio files the book has, sent with each of them
 */
data class StorytellerUploadFile(
    val path: String,
    val name: String,
    val mediaType: String,
    val totalAudioFiles: Int = 1,
)

enum class StorytellerUploadFailure {
    /** 401/403: the account lacks `bookCreate` (or `bookUpdate` for details). */
    NoPermission,
    Offline,
    FileMissing,
    Failed,
}

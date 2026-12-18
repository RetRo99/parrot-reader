package com.retro99.server.api

import com.github.michaelbull.result.Result
import com.github.michaelbull.result.map

/**
 * Sends a book to an Audiobookshelf server: one multipart `POST /api/upload` with the whole book,
 * streamed from disk. ABS answers with no id, so the caller finds the new item by its folder
 * ([relPath]) afterwards. See `docs/cross-server-copy-r3-plan.md`.
 */
interface AudiobookshelfBookUploader {
    /** The first library of media type `book` and its first folder. */
    suspend fun uploadFolder(serverId: String): Result<AudiobookshelfUploadFolder, AudiobookshelfUploadFailure>

    /** Every folder of every book library, to pick where an upload goes; empty when there is none. */
    suspend fun uploadFolders(serverId: String): Result<List<AudiobookshelfFolderChoice>, AudiobookshelfUploadFailure> =
        uploadFolder(serverId).map { folder -> listOf(AudiobookshelfFolderChoice(folder, "")) }

    /** `author/title` as ABS names the item's folder (MiscController, sanitizeFilename). */
    fun relPath(title: String, authors: List<String>): String

    /** Whether [relPath] exists in [folder] (`POST /api/filesystem/pathexists`). */
    suspend fun folderExists(
        serverId: String,
        folder: AudiobookshelfUploadFolder,
        relPath: String,
    ): Result<Boolean, AudiobookshelfUploadFailure>

    /**
     * Uploads [file] into [folder] under [title] and [authors]. [maxBodyBytes]: a body over it is
     * refused before sending ([AudiobookshelfUploadFailure.TooBig]). [onProgress] gets the bytes
     * of the file written so far. Null when ABS answered 200.
     */
    suspend fun upload(
        serverId: String,
        folder: AudiobookshelfUploadFolder,
        title: String,
        authors: List<String>,
        file: AudiobookshelfUploadFile,
        maxBodyBytes: Long?,
        onProgress: suspend (sentBytes: Long) -> Unit,
    ): AudiobookshelfUploadFailure?

    /** The id of the item in [libraryId] whose folder is [relPath] in [folderId]; null when none yet. */
    suspend fun findItem(
        serverId: String,
        libraryId: String,
        folderId: String,
        relPath: String,
    ): Result<String?, AudiobookshelfUploadFailure>

    /** Whether the account may upload (`canUpload`); Unknown when the server can't be asked. */
    suspend fun addPermission(serverId: String): DetailsEditPermission
}

/** Where an upload goes: a library, one of its folders and that folder's path on the server. */
data class AudiobookshelfUploadFolder(val libraryId: String, val folderId: String, val folderPath: String)

/** A folder to pick: [libraryName] and the folder's path on the server ([AudiobookshelfUploadFolder.folderPath]). */
data class AudiobookshelfFolderChoice(val folder: AudiobookshelfUploadFolder, val libraryName: String)

/** [path] on this device, sent as [name]. */
data class AudiobookshelfUploadFile(val path: String, val name: String)

enum class AudiobookshelfUploadFailure {
    /** 401/403: the account lacks `upload` or the library. */
    NoPermission,
    Offline,
    FileMissing,

    /** The body is over the request cap (the web connector's 16 MiB). */
    TooBig,

    /** The server has no book library with a folder. */
    NoLibrary,
    Failed,
}

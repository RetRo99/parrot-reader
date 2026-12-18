package com.retro99.server.dropbox

import com.retro99.base.result.AppResult
import com.retro99.epub.api.EpubFileCheck
import com.retro99.epub.api.EpubFileChecker
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

/**
 * What the app knows about Dropbox books on this device: the reader's downloaded files, what a file says
 * about itself, and the audio prepared from it. Implemented in the app, so this module reads no reader code.
 */
interface DropboxDevice {
    /** The downloaded file of the book, or null when it was never downloaded here. */
    fun copyPath(bookUuid: String): String?

    /**
     * Downloads the book again over its copy: the old copy stays until the new file is whole and
     * has passed [DropboxFileInspector], so a failure (or no network) keeps what the reader opens.
     */
    suspend fun fetch(serverId: String, bookUuid: String, filePath: String): AppResult<String>

    /** Title, author, description and cover of the file at [path]; null when it cannot be read. */
    suspend fun metadata(bookUuid: String, path: String): DropboxFileMetadata?

    /** Removes [path], the old copy, after an update that saved the new file under another name (a changed kind). */
    suspend fun discardCopyFile(path: String) = Unit

    /** The book's file was replaced: its prepared audio and read aloud place no longer fit. */
    suspend fun forgetPreparedAudio(bookUuid: String)

    /** Saves a cover picture read from Dropbox for the book and returns its `file://` address, or null when it cannot be saved. */
    suspend fun saveCover(bookUuid: String, bytes: ByteArray): String? = null

    /** Deletes the cover a Range read saved (the book's file was replaced by one with no cover). */
    suspend fun removeCover(bookUuid: String) = Unit

    /** The server is gone: the book's downloaded file and prepared audio leave this device. Its place and highlights stay. */
    suspend fun removeCopy(bookUuid: String) = Unit
}

/** No device: nothing is downloaded, so nothing is stale and no gone book is kept. */
object NoDropboxDevice : DropboxDevice {
    override fun copyPath(bookUuid: String): String? = null
    override suspend fun fetch(serverId: String, bookUuid: String, filePath: String): AppResult<String> =
        com.github.michaelbull.result.Err(com.retro99.base.result.AppError.UnknownError(UnsupportedOperationException("No device")))
    override suspend fun metadata(bookUuid: String, path: String): DropboxFileMetadata? = null
    override suspend fun forgetPreparedAudio(bookUuid: String) = Unit
}

/** [coverUrl] is a `file://` address of a picture the app saved. Everything here is the owner's. */
class DropboxFileMetadata(
    val title: String?,
    val authors: List<String>,
    val description: String?,
    val coverUrl: String?,
) {
    override fun toString() = "DropboxFileMetadata"
}

/** Where a book stands against the file in Dropbox and the copy on this device, for the labels of Run 5. */
enum class DropboxCopyState {
    /** Not a book of this shelf. */
    Missing,
    NotDownloaded,
    Current,
    /** The file in Dropbox was replaced; the copy here is the older one. */
    Stale,
    /** The file left the folder (or Dropbox); the copy here is all that remains. */
    Gone,
}

sealed interface DropboxUpdateResult {
    data object Updated : DropboxUpdateResult
    /** Not stale, not downloaded, or gone: nothing to fetch. */
    data object NothingToUpdate : DropboxUpdateResult
    /** The old copy is untouched. [error] is a download error (or a [DropboxFileProblem] inside an unknown error). */
    class Failed(val error: com.retro99.base.result.AppError) : DropboxUpdateResult {
        override fun toString() = "Failed"
    }
}

/** A downloaded file Parrot will not open. The message is fixed text for the user and names nothing. */
class DropboxFileProblem(val kind: Kind) : Exception(
    when (kind) {
        Kind.Protected -> "This book is protected (DRM), so Parrot cannot open it."
        Kind.Broken -> "This file is damaged or is not a book Parrot can open."
    },
) {
    enum class Kind { Protected, Broken }
}

/**
 * Looks at a downloaded file before it is kept: an EPUB (not encrypted), a PDF or a CBZ comic. Like
 * Parrot's own import, an EPUB is refused only when it is protected: the strict archive check also
 * refuses files the reader opens (mimetype not first, trailing bytes, odd names).
 */
@Single
class DropboxFileInspector(@Provided private val checker: EpubFileChecker) {
    suspend fun problem(path: String): DropboxFileProblem? {
        val head = checker.readHead(path, HEAD_BYTES) ?: return DropboxFileProblem(DropboxFileProblem.Kind.Broken)
        if (head.header.contains(PDF)) return null
        val names = head.zipEntryNames ?: return DropboxFileProblem(DropboxFileProblem.Kind.Broken)
        return when (checker.check(path)) {
            EpubFileCheck.Valid -> null
            EpubFileCheck.Protected -> DropboxFileProblem(DropboxFileProblem.Kind.Protected)
            is EpubFileCheck.NotAnEpub ->
                if (EPUB_CONTAINER in names || checker.readComic(path) != null) null
                else DropboxFileProblem(DropboxFileProblem.Kind.Broken)
        }
    }

    private fun ByteArray.contains(part: ByteArray) =
        (0..size - part.size).any { start -> part.indices.all { this[start + it] == part[it] } }

    private companion object {
        // Viewers accept junk before %PDF within the first 1024 bytes.
        const val HEAD_BYTES = 1024
        const val EPUB_CONTAINER = "META-INF/container.xml"
        val PDF = "%PDF".encodeToByteArray()
    }
}

/** True only on a connection that is not metered (Wi-Fi). False when unknown: the cover pass then makes no request. */
fun interface DropboxNetwork {
    fun isUnmetered(): Boolean
}

/**
 * The web's rule, from `navigator.onLine` and `navigator.connection` (null where the browser has none:
 * Firefox, Safari, mostly computers, so unmetered). shortcut: an iPhone hotspot shows as Wi-Fi, as on the phones.
 */
fun browserConnectionUnmetered(onLine: Boolean, saveData: Boolean?, type: String?, effectiveType: String?): Boolean =
    onLine && saveData != true && type != "cellular" && effectiveType !in setOf("slow-2g", "2g", "3g")

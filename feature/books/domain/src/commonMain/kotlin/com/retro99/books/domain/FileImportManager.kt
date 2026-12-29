package com.retro99.books.domain

import com.retro99.base.result.AppResult
import io.github.vinceglb.filekit.PlatformFile

/**
 * Imports EPUB files into your library.
 */
interface FileImportManager {
    /**
     * Copies the file into app storage, reads its metadata and adds it to your library.
     * A file whose content is already known is attached to the existing book.
     *
     * @return the book the file belongs to, new or existing
     */
    suspend fun importEpubFile(platformFile: PlatformFile): AppResult<ImportedBookFile>

    /** [importEpubFile] for a book Parrot holds in memory (the [StarterLibrary]), named [fileName]. */
    suspend fun importEpubBytes(fileName: String, bytes: ByteArray): AppResult<ImportedBookFile>
}

/** Prepares a catalogue file for the ordinary staged import, using the picker’s converter. */
interface DownloadedBookPreparer {
    /**
     * Returns the path to check. A conversion writes only to [epubPath] and leaves the original
     * at [path] for the download queue to clean up. [fileName] supplies a known format extension.
     */
    suspend fun prepareDownloadedBook(path: String, epubPath: String, fileName: String): AppResult<String>
}

/** The library book an imported file was added to, and the file's media type. */
data class ImportedBookFile(
    val libraryBookId: String,
    val mediaType: String,
    /** The file's bytes were already in the library, so no book was added. */
    val alreadyOnShelf: Boolean = false,
)

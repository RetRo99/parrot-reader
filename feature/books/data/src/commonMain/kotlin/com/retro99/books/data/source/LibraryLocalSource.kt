package com.retro99.books.data.source

import com.retro99.base.result.AppResult
import com.retro99.base.result.CompletableResult
import com.github.michaelbull.result.Err
import com.github.michaelbull.result.map
import com.retro99.base.result.AppError
import com.retro99.books.data.AudiobookMetadata
import com.retro99.books.data.EpubMetadata
import com.retro99.books.domain.BookFileProvenance
import com.retro99.books.domain.model.BookKind
import com.retro99.database.api.cloudfiles.CloudBookFileEntity
import com.retro99.database.api.library.DeviceFileEntity
import kotlinx.coroutines.flow.Flow

/** Your library as stored on this device: books, their device files and Parrot files. */
interface LibraryLocalSource {
    /**
     * Adds a staged file to the library. Returns the book it belongs to and whether the
     * book is new.
     */
    suspend fun addStagedFile(file: ImportedFileCandidate): AppResult<AddedLibraryFile>

    /**
     * Adds staged audiobook tracks to the library as one folder: a new book, the book that
     * already has these tracks, or [ImportedAudiobookCandidate.addToLibraryBookId].
     */
    suspend fun addStagedAudiobook(audiobook: ImportedAudiobookCandidate): AppResult<AddedLibraryFile> =
        Err(AppError.UnknownError(Throwable("Audiobooks are not stored on this platform")))

    /** Adds an imported file. Returns the book it belongs to (new or existing). */
    suspend fun addImportedFile(file: ImportedFileCandidate): AppResult<String> =
        addStagedFile(file).map { added -> added.libraryBookId }

    /**
     * Settles imports a dead process left half-done: an import whose rows were written is
     * kept, any other has its library file and cover removed. Safe to call at any time.
     */
    suspend fun reconcileInterruptedImports()

    /** The book kept on this device with this file hash or converted ebook source hash, if any. */
    suspend fun findBookWithDeviceFile(algorithm: String, hash: String): String?

    fun observeLibrary(): Flow<List<LibraryBookRecord>>

    suspend fun getLibraryBook(libraryBookId: String): LibraryBookRecord?

    suspend fun deleteBookFromDevice(libraryBookId: String): CompletableResult
}

/**
 * A file copied into app storage and read, but not yet part of the library.
 *
 * @param origin one of the `DeviceFileEntity.ORIGIN_*` values
 */
data class ImportedFileCandidate(
    val stagedPath: String,
    val mediaType: String,
    val fileSize: Long,
    val contentHash: String,
    val contentHashAlgorithm: String,
    val metadata: EpubMetadata,
    val origin: String = DeviceFileEntity.ORIGIN_IMPORT,
    val provenance: BookFileProvenance? = null,
    /** What the file is; the library file keeps its extension ([BookKind.value]). */
    val kind: BookKind = BookKind.EPUB,
    /**
     * The hash that names the book: [contentHash] unless a conversion came between the picked file and
     * the stored one, then the picked file's. [contentHash] stays the stored file's, which is what is uploaded.
     */
    val sourceContentHash: String = contentHash,
    /** The user picked this file, so an unseen cloud deletion can still be deliberately reversed. */
    val allowCloudRevival: Boolean = false,
)

/** Staged audiobook tracks, read and hashed, in play order. */
data class ImportedAudiobookCandidate(
    val tracks: List<ImportedAudioTrack>,
    /** Over the track list: see `StagedAudiobookImporter`. */
    val contentHash: String,
    val contentHashAlgorithm: String,
    val metadata: AudiobookMetadata,
    val addToLibraryBookId: String? = null,
) {
    val fileSize: Long get() = tracks.sumOf(ImportedAudioTrack::sizeBytes)
}

data class ImportedAudioTrack(
    val stagedPath: String,
    /** Kept on the library file: mp3, m4a, m4b... */
    val extension: String,
    val sizeBytes: Long,
    val contentHash: String,
)

/** The book a staged file ended up in. */
data class AddedLibraryFile(
    val libraryBookId: String,
    val isNewBook: Boolean,
)

/** A library book and its copies, straight from the database. */
data class LibraryBookRecord(
    val libraryBookId: String,
    val title: String,
    val author: String?,
    val description: String?,
    val coverPath: String?,
    val publicationDate: String?,
    val addedAt: String,
    val lastOpenedAt: String?,
    val deviceFiles: List<DeviceFileEntity>,
    val parrotFiles: List<CloudBookFileEntity>,
    /** Device-file rows whose file is not on disk; they are not in [deviceFiles]. */
    val missingDeviceFiles: List<DeviceFileEntity> = emptyList(),
    val isbn: String? = null,
    /** A Parrot Cloud content notice waits for the owner; the book stays listed until it is dismissed. */
    val hasContentNotice: Boolean = false,
    /** Every audiobook track's length in play order; null until each one is measured. */
    val audioTrackDurationsMs: List<Long>? = null,
    /** How many audiobook tracks this device has; null without an audiobook. */
    val audioTrackCount: Int? = null,
    /** From the tags of an audiobook the user added (`metadata_json`). */
    val narrator: String? = null,
    val series: String? = null,
    val seriesPart: String? = null,
)

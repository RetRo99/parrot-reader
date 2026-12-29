package com.retro99.books.domain

import com.retro99.base.result.AppResult
import com.retro99.base.result.ExpectedFailure

/**
 * Adds an EPUB that is already on this device's disk to your library. The file picker and
 * catalogue downloads both end here.
 */
interface StagedBookImportManager {
    /**
     * Reads the staged file's metadata, hashes it and moves it into the library. The file
     * is streamed and moved, never read into memory whole.
     *
     * A file whose bytes are already known is attached to the existing book, which keeps
     * its progress, positions and annotations. Different bytes always become a new book,
     * even with the same title or ISBN.
     *
     * On success the staged file is gone: moved into the library, or deleted when the
     * library already had it. On failure it is left where it is, for the caller to retry
     * or delete. A file whose book metadata cannot be read fails with [StagedBookNotReadable]
     * as the error's throwable; any other failure is this device (storage, database).
     */
    suspend fun importStagedEpub(file: StagedBookFile): AppResult<StagedBookImportResult>

    /**
     * Settles imports that a closed or crashed Parrot left half-done, so the library never
     * lists a book without its file and keeps no file without a book. Call it after a
     * restart before asking [findBookOnDevice]; calling it again is harmless.
     */
    suspend fun settleInterruptedImports()

    /**
     * The library book on this device matching the original or imported file bytes, or null.
     *
     * @param contentSha256 lower-case hex SHA-256 of the whole file
     */
    suspend fun findBookOnDevice(contentSha256: String): String?
}

/**
 * A complete EPUB waiting in a staging location.
 *
 * @param path absolute path on local disk. It must end in `.epub`, or the metadata reader
 *   does not recognize the format.
 * @param provenance where the file came from, when it did not come from the file picker
 */
data class StagedBookFile(
    val path: String,
    val origin: BookFileOrigin,
    val provenance: BookFileProvenance? = null,
    /** The picked file's own name, when known: a comic without ComicInfo.xml is titled by it. */
    val fileName: String? = null,
    /** The catalogue entry's title: the book's title when the file itself names none. */
    val title: String? = null,
    /**
     * SHA-256 of the picked file when [path] is a conversion of it (a MOBI, FB2, DOCX or TXT made into an EPUB):
     * the book is named by the file the reader has, not by Parrot's converter's output.
     */
    val originalContentHash: String? = null,
)

/** How a file got onto this device. */
enum class BookFileOrigin {
    /** Picked by you from this device's files. */
    Import,

    /** Downloaded from a catalogue you browsed. */
    CatalogueDownload,
}

/**
 * The catalogue publication a file was acquired from. Identifiers only: never a signed
 * link, a header or a password.
 */
data class BookFileProvenance(
    val sourceId: String,
    val publicationKey: String,
    val representationKey: String? = null,
)

data class StagedBookImportResult(
    val libraryBookId: String,
    val mediaType: String,
    val outcome: StagedBookImportOutcome,
)

enum class StagedBookImportOutcome {
    /** The bytes were new, so a new library book was created. */
    NewBook,

    /** The library already had these exact bytes; the file belongs to that book. */
    ExistingBook,
}

/** The staged file is there, but it is not a book the library can read. */
class StagedBookNotReadable(message: String?) : Exception(message)

/** The staged file is locked: encrypted EPUB content (DRM), or a PDF that needs a [passwordProtected] password. */
class StagedBookProtected(val passwordProtected: Boolean = false) : Exception(), ExpectedFailure

/** A file Parrot will not add, for [reason]; what to tell the reader follows from it. */
class StagedBookRefused(val reason: ImportRefusal) : Exception(reason.name), ExpectedFailure

enum class ImportRefusal {
    /** A Kindle or Palm format that does not convert: KFX, AZW4, TEXtREAd, dictionaries. */
    OtherKindleFormat,

    /** Cut short or damaged, or named as a Kindle book without being one. */
    Damaged,

    /** A ZIP with no FB2, DOCX, EPUB or comic pictures in it. */
    ZipHasNoBook,

    /** Past a limit of the converter, or more than this device's memory holds. */
    TooLarge,

    /** The converter could not run. Says nothing about the book: trying again can work. */
    ConverterFailed,

    /** The picked file is gone or no longer opens for Parrot (moved, deleted, access taken back). Picking it again can work. */
    NotReadable,
}

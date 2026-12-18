package com.retro99.books.data

import com.github.michaelbull.result.Err
import com.github.michaelbull.result.andThen
import com.github.michaelbull.result.map
import com.github.michaelbull.result.mapError
import com.retro99.base.result.AppError
import com.retro99.base.result.AppResult
import com.retro99.books.data.source.ImportedFileCandidate
import com.retro99.books.data.source.LibraryLocalSource
import com.retro99.books.domain.BookFileOrigin
import com.retro99.books.domain.StagedBookFile
import com.retro99.books.domain.StagedBookImportManager
import com.retro99.books.domain.StagedBookImportOutcome
import com.retro99.books.domain.StagedBookImportResult
import com.retro99.books.domain.ImportRefusal
import com.retro99.books.domain.StagedBookNotReadable
import com.retro99.books.domain.ImportedBookFile
import com.retro99.books.domain.StagedBookProtected
import com.retro99.books.domain.StagedBookRefused
import com.retro99.books.domain.titleFromFileName
import com.retro99.books.domain.model.BookKind
import com.retro99.books.domain.model.BookType
import com.retro99.books.domain.model.ReaderCapabilities
import com.retro99.database.api.library.DeviceFileEntity
import com.retro99.epub.api.EpubFileCheck
import com.retro99.epub.api.EpubFileProblem
import com.retro99.epub.api.EpubFileChecker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single
import kotlin.coroutines.cancellation.CancellationException

/**
 * Reads a staged EPUB (or CBZ comic) and hands it to [LibraryLocalSource], which decides which book it
 * belongs to. Holds no state: [LibraryLocalSource] is what serializes imports.
 */
@Single(binds = [StagedBookImportManager::class])
internal class StagedBookImporter(
    @Provided private val metadataExtractor: EpubMetadataExtractor,
    @Provided private val libraryLocalSource: LibraryLocalSource,
    @Provided private val epubFileChecker: EpubFileChecker,
) : StagedBookImportManager {

    /** The kinds that import; tests set it, the app keeps this platform's readers. */
    internal var readableKinds: Set<BookKind> = ReaderCapabilities.readableKinds

    override suspend fun importStagedEpub(file: StagedBookFile): AppResult<StagedBookImportResult> =
        try {
            import(file) { unreadable -> AppError.UnknownError(StagedBookNotReadable(unreadable.message)) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Err(AppError.UnknownError(e))
        }

    override suspend fun settleInterruptedImports() = libraryLocalSource.reconcileInterruptedImports()

    override suspend fun findBookOnDevice(contentSha256: String): String? =
        libraryLocalSource.findBookWithDeviceFile(CONTENT_HASH_ALGORITHM, contentSha256)

    /** [importStagedEpub] for the file pickers, which report a thrown exception themselves. */
    suspend fun importOrThrow(file: StagedBookFile, allowCloudRevival: Boolean = false): AppResult<StagedBookImportResult> =
        import(file, allowCloudRevival) { it }

    private suspend fun import(
        file: StagedBookFile,
        allowCloudRevival: Boolean = false,
        unreadable: (AppError) -> AppError,
    ): AppResult<StagedBookImportResult> = withContext(Dispatchers.IO) {
        // Content decides the kind. A kind this platform's reader can't open gets the same
        // "can't import" error as any unreadable file.
        // No head (fakes; a web book without a packed file) keeps the EPUB path.
        val head = epubFileChecker.readHead(file.path, BookKind.HEADER_BYTES)
        val kind = if (head == null) BookKind.EPUB else BookKind.detect(head.header, head.zipEntryNames)
        // Comics import before their reader exists (C1); they open the "later version" view.
        if (kind == BookKind.COMIC) return@withContext importComic(file, allowCloudRevival, unreadable)
        if (kind == null || kind !in readableKinds) {
            // No known kind: not a book at all (a text file, a zip with no package). The pickers tell the reader so.
            val cause = if (kind == null) StagedBookRefused(ImportRefusal.Damaged) else Throwable("Not readable here: ${kind.value}")
            return@withContext Err(unreadable(AppError.UnknownError(cause)))
        }
        if (kind == BookKind.EPUB) {
            val check = epubFileChecker.check(file.path)
            if (check == EpubFileCheck.Protected) return@withContext Err(AppError.UnknownError(StagedBookProtected()))
            // Certainly no EPUB (no container.xml, or no package document by any reading): no reader opens it.
            // Android's metadata read fails on it, the iPhone's returns empty metadata. A MOBI or AZW3 is converted
            // to an EPUB with its container before it gets here, so it is unaffected.
            if (epubFileChecker.containerProblem(file.path) in UNOPENABLE_PROBLEMS) {
                return@withContext Err(AppError.UnknownError(StagedBookRefused(ImportRefusal.Damaged)))
            }
        }
        val fileSize = fileSizeBytes(file.path)
        if (fileSize == 0L) {
            return@withContext Err(AppError.UnknownError(StagedBookRefused(ImportRefusal.Damaged)))
        }

        // The PDF extractor reports a password-protected PDF as StagedBookProtected.
        metadataExtractor.extractMetadata(file.path).mapError { error ->
            if ((error as? AppError.UnknownError)?.throwable is StagedBookProtected) error else unreadable(error)
        }.andThen { metadata ->
            val mediaType = if (kind == BookKind.EPUB && metadata.hasMediaOverlays) {
                BookType.READALOUD.value
            } else {
                BookType.EBOOK.value
            }
            addToLibrary(file, mediaType, fileSize, metadata.copy(title = file.bookTitle(metadata.title)), kind, allowCloudRevival)
        }
    }

    /** A CBZ: title from ComicInfo.xml (else its series and number, else the file name), cover = first page. */
    private suspend fun importComic(
        file: StagedBookFile,
        allowCloudRevival: Boolean,
        unreadable: (AppError) -> AppError,
    ): AppResult<StagedBookImportResult> {
        val fileSize = fileSizeBytes(file.path)
        val comic = epubFileChecker.readComic(file.path)
        if (fileSize == 0L || comic == null) {
            return Err(unreadable(AppError.UnknownError(Throwable("Not a comic Parrot can open"))))
        }
        val title = comic.title
            ?: comic.series?.let { series -> listOfNotNull(series, comic.number).joinToString(" ") }
            ?: file.bookTitle(null, hyphensAsSpaces = false)
        val metadata = EpubMetadata(
            title = title,
            author = comic.writer,
            description = null,
            coverBytes = comic.cover?.let { picture -> metadataExtractor.coverFromPicture(file.path, picture) },
            hasMediaOverlays = false,
            publicationDate = null,
        )
        return addToLibrary(file, BookType.EBOOK.value, fileSize, metadata, BookKind.COMIC, allowCloudRevival)
    }

    private suspend fun addToLibrary(
        file: StagedBookFile,
        mediaType: String,
        fileSize: Long,
        metadata: EpubMetadata,
        kind: BookKind,
        allowCloudRevival: Boolean,
    ): AppResult<StagedBookImportResult> {
        val contentHash = calculateFileContentHash(file.path)
        return libraryLocalSource.addStagedFile(
            ImportedFileCandidate(
                stagedPath = file.path,
                mediaType = mediaType,
                fileSize = fileSize,
                contentHash = contentHash,
                contentHashAlgorithm = CONTENT_HASH_ALGORITHM,
                sourceContentHash = file.originalContentHash ?: contentHash,
                metadata = metadata,
                origin = file.origin.deviceFileOrigin(),
                provenance = file.provenance,
                kind = kind,
                allowCloudRevival = allowCloudRevival,
            ),
        ).map { added ->
            StagedBookImportResult(
                libraryBookId = added.libraryBookId,
                mediaType = mediaType,
                outcome = if (added.isNewBook) {
                    StagedBookImportOutcome.NewBook
                } else {
                    StagedBookImportOutcome.ExistingBook
                },
            )
        }
    }

    private fun BookFileOrigin.deviceFileOrigin(): String = when (this) {
        BookFileOrigin.Import -> DeviceFileEntity.ORIGIN_IMPORT
        BookFileOrigin.CatalogueDownload -> DeviceFileEntity.ORIGIN_CATALOGUE_DOWNLOAD
    }
}

/**
 * The title the file names, unless it names none: the platform readers then report the staged
 * copy's own name (or "Untitled"), which is no title. Then the catalogue entry's title, else the
 * picked file's name without its extension.
 */
internal fun StagedBookFile.bookTitle(extracted: String?, hyphensAsSpaces: Boolean = true): String {
    val stagedName = path.substringAfterLast('/').substringBeforeLast('.')
    return fileTitle(extracted, path)
        ?: title?.takeUnless { it.isBlank() }
        ?: fileName?.takeUnless { it.substringBeforeLast('.').isBlank() }?.let { titleFromFileName(it, hyphensAsSpaces) }
        ?: stagedName
}

/** The title [EpubMetadataExtractor] read from the file at [path], or null when it is only a placeholder ("Untitled", the copy's own name). */
fun fileTitle(extracted: String?, path: String): String? {
    val ownName = path.substringAfterLast('/').substringBeforeLast('.')
    return extracted?.trim()?.takeUnless { it.isEmpty() || it == UNTITLED || it == ownName }
}

private const val UNTITLED = "Untitled"

/** A staged copy's extension: the picked file's own (lowercase, letters and digits), else epub. */
internal fun stagedExtension(extension: String): String =
    extension.lowercase().takeIf { it.isNotEmpty() && it.length <= 8 && it.all(Char::isLetterOrDigit) } ?: "epub"

private val UNOPENABLE_PROBLEMS = setOf(EpubFileProblem.NoContainer, EpubFileProblem.NoPackageDocument)

/** What the file pickers report of an import: the book, and whether it was already on the shelf. */
internal fun StagedBookImportResult.asImportedBookFile() =
    ImportedBookFile(libraryBookId, mediaType, alreadyOnShelf = outcome == StagedBookImportOutcome.ExistingBook)

/** A locked file: a PDF that asks for a password says so; anything else locked (an EPUB) is DRM. */
internal fun lockedFileRefusal(isPdf: Boolean) = StagedBookProtected(passwordProtected = isPdf)

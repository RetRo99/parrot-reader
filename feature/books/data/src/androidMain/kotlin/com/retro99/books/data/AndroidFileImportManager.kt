package com.retro99.books.data

import android.content.Context
import com.github.michaelbull.result.Err
import com.github.michaelbull.result.getOrElse
import com.github.michaelbull.result.map
import com.retro99.analytics.api.Analytics
import com.retro99.analytics.api.DiagnosticContext
import com.retro99.base.result.AppError
import com.retro99.base.result.AppResult
import com.retro99.books.data.source.LibraryLocalSource
import com.retro99.books.domain.BookFileOrigin
import com.retro99.books.domain.DownloadedBookPreparer
import com.retro99.books.domain.FileImportManager
import com.retro99.books.domain.ImportedBookFile
import com.retro99.books.domain.model.BookKind
import com.retro99.books.domain.ImportRefusal
import com.retro99.books.domain.StagedBookFile
import com.retro99.books.domain.StagedBookRefused
import com.retro99.epub.api.EpubFileChecker
import com.retro99.mobi.api.MobiConverter
import com.retro99.mobi.implementation.MobiConverterImpl
import io.github.vinceglb.filekit.PlatformFile
import io.github.vinceglb.filekit.extension
import io.github.vinceglb.filekit.name
import io.github.vinceglb.filekit.source
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.io.asInputStream
import kotlinx.io.buffered
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.util.UUID
import kotlin.coroutines.cancellation.CancellationException

/**
 * Android implementation of [FileImportManager]. Copies the picked file into the cache and
 * hands the copy to [StagedBookImporter].
 */
@Single(binds = [FileImportManager::class, DownloadedBookPreparer::class])
class AndroidFileImportManager(
    @Provided private val context: Context,
    @Provided private val metadataExtractor: EpubMetadataExtractor,
    @Provided private val libraryLocalSource: LibraryLocalSource,
    @Provided private val epubFileChecker: EpubFileChecker,
    @Provided private val analytics: Analytics,
) : FileImportManager, DownloadedBookPreparer {

    private val stagedBookImporter = StagedBookImporter(metadataExtractor, libraryLocalSource, epubFileChecker)

    internal var mobiConverter: MobiConverter = MobiConverterImpl()

    override suspend fun prepareDownloadedBook(path: String, epubPath: String, fileName: String): AppResult<String> =
        withContext(Dispatchers.IO) { prepareBook(path, fileName, epubPath) }

    private suspend fun prepareBook(path: String, fileName: String?, epubPath: String = convertedEpubPath(path)) =
        stageMobiAsEpub(
            stagedPath = path,
            epubFileChecker = epubFileChecker,
            converter = mobiConverter,
            fits = ::mobiFitsHeap,
            read = ::readOrNullWhenOutOfMemory,
            write = { path, bytes -> File(path).writeBytes(bytes) },
            fileName = fileName,
            epubPath = epubPath,
        )

    override suspend fun importEpubFile(
        platformFile: PlatformFile,
    ): AppResult<ImportedBookFile> = importCopy(platformFile.extension, platformFile.name, allowCloudRevival = true) { stagedFile ->
        platformFile.source().buffered().asInputStream().use { input -> copyPickedStream(input, stagedFile) }
    }

    override suspend fun importEpubBytes(fileName: String, bytes: ByteArray): AppResult<ImportedBookFile> =
        importCopy(fileName = fileName) { stagedFile -> stagedFile.writeBytes(bytes) }

    /** Imports what [copyPickedFileTo] writes. The staged copy is always gone afterwards. */
    internal suspend fun importCopy(
        extension: String = "epub",
        fileName: String? = null,
        allowCloudRevival: Boolean = false,
        copyPickedFileTo: suspend (File) -> Unit,
    ): AppResult<ImportedBookFile> = withContext(Dispatchers.IO) {
        // Keep the picked file's extension so Readium recognizes the staged file format.
        var stagedFile = File(context.cacheDir, "${UUID.randomUUID()}.tmp.${stagedExtension(extension)}")
        val picked = stagedFile
        // Every way out removes both: the copy, and the converted EPUB a failed write may leave beside it.
        fun cleanUp() {
            picked.delete()
            File(convertedEpubPath(picked.path)).delete()
            stagedFile.delete()
        }
        try {
            try {
                copyPickedFileTo(stagedFile)
            } catch (e: Exception) {
                if (e is CancellationException || !e.isPickedFileGone()) throw e
                cleanUp()
                return@withContext Err(AppError.UnknownError(StagedBookRefused(ImportRefusal.NotReadable)))
            }
            val toImport = prepareBook(stagedFile.path, fileName).getOrElse { refusal ->
                cleanUp()
                return@withContext Err(refusal)
            }
            val originalHash = originalHashWhenConverted(stagedFile.path, toImport)
            if (toImport != stagedFile.path) {
                stagedFile.delete()
                stagedFile = File(toImport)
            }
            // A name with no extension: its content names the one Readium and the PDF password check go by.
            if (extension.isEmpty()) stagedFile = stagedFile.renamedForContent()

            stagedBookImporter.importOrThrow(
                StagedBookFile(
                    path = stagedFile.absolutePath,
                    origin = BookFileOrigin.Import,
                    fileName = fileName,
                    originalContentHash = originalHash,
                ),
                allowCloudRevival = allowCloudRevival,
            ).map { imported -> imported.asImportedBookFile() }
                .also { stagedFile.delete() }
        } catch (e: CancellationException) {
            cleanUp()
            throw e
        } catch (e: Exception) {
            cleanUp()
            analytics.logException(e, DiagnosticContext(operation = "import_epub", outcome = "failed"))
            Err(AppError.UnknownError(e))
        }
    }

    private suspend fun File.renamedForContent(): File {
        val head = epubFileChecker.readHead(path, BookKind.HEADER_BYTES) ?: return this
        val kind = BookKind.detect(head.header, head.zipEntryNames) ?: return this
        val renamed = File(parentFile, "$nameWithoutExtension.${kind.value}")
        return if (renameTo(renamed)) renamed else this
    }
}

private fun mobiFitsHeap(inputBytes: Long): Boolean {
    val runtime = Runtime.getRuntime()
    val free = runtime.maxMemory() - (runtime.totalMemory() - runtime.freeMemory())
    return mobiHasRoom(freeBytes = free, inputBytes = inputBytes)
}

private fun readOrNullWhenOutOfMemory(path: String): ByteArray? = try {
    File(path).readBytes()
} catch (_: OutOfMemoryError) {
    null
}

/** Copies in chunks: a picked book can be hundreds of MB, more than the app's heap (it once was read whole). */
internal fun copyPickedStream(input: InputStream, stagedFile: File) {
    FileOutputStream(stagedFile).use { output -> input.copyTo(output) }
}

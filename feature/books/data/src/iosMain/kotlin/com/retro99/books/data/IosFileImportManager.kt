@file:OptIn(ExperimentalForeignApi::class)

package com.retro99.books.data

import com.github.michaelbull.result.Err
import com.github.michaelbull.result.getOrElse
import com.github.michaelbull.result.map
import com.retro99.base.result.AppError
import com.retro99.base.result.AppResult
import com.retro99.books.data.source.LibraryLocalSource
import com.retro99.books.domain.BookFileOrigin
import com.retro99.books.domain.DownloadedBookPreparer
import com.retro99.books.domain.FileImportManager
import com.retro99.books.domain.ImportedBookFile
import com.retro99.books.domain.StagedBookFile
import com.retro99.epub.api.EpubFileChecker
import com.retro99.mobi.api.MobiConverter
import com.retro99.mobi.implementation.MobiConverterImpl
import io.github.vinceglb.filekit.PlatformFile
import io.github.vinceglb.filekit.extension
import io.github.vinceglb.filekit.name
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.CFunction
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.invoke
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single
import platform.Foundation.NSData
import platform.Foundation.NSFileManager
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSProcessInfo
import platform.Foundation.NSURL
import platform.Foundation.NSUUID
import platform.Foundation.create
import platform.Foundation.dataWithContentsOfFile
import platform.Foundation.writeToFile
import platform.posix.RTLD_DEFAULT
import platform.posix.dlsym
import platform.posix.memcpy
import kotlin.coroutines.cancellation.CancellationException

/**
 * iOS implementation of [FileImportManager]. Copies the picked file into the temporary
 * directory and hands the copy to [StagedBookImporter].
 */
@Single(binds = [FileImportManager::class, DownloadedBookPreparer::class])
class IosFileImportManager(
    @Provided private val metadataExtractor: EpubMetadataExtractor,
    @Provided private val libraryLocalSource: LibraryLocalSource,
    @Provided private val epubFileChecker: EpubFileChecker,
) : FileImportManager, DownloadedBookPreparer {

    private val stagedBookImporter = StagedBookImporter(metadataExtractor, libraryLocalSource, epubFileChecker)
    internal var mobiConverter: MobiConverter = MobiConverterImpl()

    // The memory this app may still use before iOS ends it; Kotlin/Native cannot catch running out.
    internal var availableMemory: () -> Long = ::availableMemoryBytes

    override suspend fun prepareDownloadedBook(path: String, epubPath: String, fileName: String): AppResult<String> =
        withContext(Dispatchers.IO) { prepareBook(path, fileName, epubPath) }

    private suspend fun prepareBook(path: String, fileName: String?, epubPath: String = convertedEpubPath(path)) =
        stageMobiAsEpub(
            stagedPath = path,
            epubFileChecker = epubFileChecker,
            converter = mobiConverter,
            fits = { size -> mobiHasRoom(freeBytes = availableMemory(), inputBytes = size) },
            read = ::readFileBytes,
            write = { path, bytes -> check(writeFileBytes(path, bytes)) { "Failed to write the EPUB" } },
            fileName = fileName,
            epubPath = epubPath,
        )

    override suspend fun importEpubFile(
        platformFile: PlatformFile,
    ): AppResult<ImportedBookFile> = importCopy(platformFile.extension, platformFile.name, allowCloudRevival = true) { stagedPath ->
        NSFileManager.defaultManager.copyItemAtURL(platformFile.nsUrl, NSURL.fileURLWithPath(stagedPath), error = null)
    }

    override suspend fun importEpubBytes(fileName: String, bytes: ByteArray): AppResult<ImportedBookFile> =
        importCopy("epub", fileName) { stagedPath -> writeFileBytes(stagedPath, bytes) }

    /** Imports what [copyTo] writes at the staged path (false: nothing was written). The staged copy is always gone afterwards. */
    private suspend fun importCopy(
        extension: String,
        fileName: String?,
        allowCloudRevival: Boolean = false,
        copyTo: (stagedPath: String) -> Boolean,
    ): AppResult<ImportedBookFile> = withContext(Dispatchers.IO) {
        val fileManager = NSFileManager.defaultManager
        // Keep the picked file's extension so the metadata reader recognizes the format.
        var stagedPath = "${NSTemporaryDirectory()}${NSUUID().UUIDString}.tmp.${stagedExtension(extension)}"
        val picked = stagedPath
        // Every way out removes both: the copy, and the converted EPUB a failed write may leave beside it.
        fun cleanUp() {
            fileManager.removeItemAtPath(picked, error = null)
            fileManager.removeItemAtPath(convertedEpubPath(picked), error = null)
            fileManager.removeItemAtPath(stagedPath, error = null)
        }
        try {
            if (!copyTo(stagedPath)) {
                cleanUp()
                return@withContext Err(AppError.UnknownError(Throwable("Failed to copy file")))
            }
            val toImport = prepareBook(stagedPath, fileName).getOrElse { refusal ->
                cleanUp()
                return@withContext Err(refusal)
            }
            val originalHash = originalHashWhenConverted(stagedPath, toImport)
            if (toImport != stagedPath) {
                fileManager.removeItemAtPath(stagedPath, error = null)
                stagedPath = toImport
            }

            stagedBookImporter.importOrThrow(
                StagedBookFile(
                    path = stagedPath,
                    origin = BookFileOrigin.Import,
                    fileName = fileName,
                    originalContentHash = originalHash,
                ),
                allowCloudRevival = allowCloudRevival,
            ).map { imported -> imported.asImportedBookFile() }
                .also { fileManager.removeItemAtPath(stagedPath, error = null) }
        } catch (e: CancellationException) {
            cleanUp()
            throw e
        } catch (e: Exception) {
            cleanUp()
            Err(AppError.UnknownError(e))
        }
    }
}

private fun readFileBytes(path: String): ByteArray? {
    val data = NSData.dataWithContentsOfFile(path) ?: return null
    val bytes = ByteArray(data.length.toInt())
    if (bytes.isNotEmpty()) bytes.usePinned { pinned -> memcpy(pinned.addressOf(0), data.bytes, data.length) }
    return bytes
}

private fun writeFileBytes(path: String, bytes: ByteArray): Boolean = bytes.usePinned { pinned ->
    NSData.create(bytes = pinned.addressOf(0), length = bytes.size.toULong()).writeToFile(path, atomically = true)
}

/**
 * os_proc_available_memory() (iOS 13+): what this app may still use before iOS ends it. The
 * Kotlin/Native platform libraries do not bind os/proc.h, so the symbol is looked up. 0 when it is
 * not there, which refuses a Kindle file rather than risks the app. The simulator always answers 0
 * (seen 2026-11-03), and it runs on the Mac's memory: no limit there.
 */
private fun availableMemoryBytes(): Long =
    if (NSProcessInfo.processInfo.environment["SIMULATOR_DEVICE_NAME"] != null) Long.MAX_VALUE else dlsym(RTLD_DEFAULT, "os_proc_available_memory")?.reinterpret<CFunction<() -> ULong>>()?.invoke()?.toLong() ?: 0L

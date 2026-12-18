package com.retro99.reader.data.source

import com.github.michaelbull.result.Err
import com.retro99.base.result.AppError
import com.retro99.base.result.AppResult
import com.retro99.books.domain.CopyFingerprints
import com.retro99.books.domain.model.BookType
import com.retro99.server.api.ServerNetworkClientProvider
import kotlinx.cinterop.ExperimentalForeignApi
import okio.FileSystem
import okio.Path.Companion.toPath
import okio.openZip
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single
import platform.Foundation.NSApplicationSupportDirectory
import platform.Foundation.NSCachesDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSNumber
import platform.Foundation.NSSearchPathDirectory
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSURL
import platform.Foundation.NSURLIsExcludedFromBackupKey
import platform.Foundation.NSUserDomainMask

@Single
actual class EbookFileDownloader(
    @Provided private val networkClientFactory: ServerNetworkClientProvider,
    @Provided private val fingerprints: CopyFingerprints,
) {

    // Application Support, not Caches: iOS may empty Caches when storage runs low, and a
    // downloaded book or audiobook must stay. Excluded from backup: it can be downloaded again.
    @OptIn(ExperimentalForeignApi::class)
    private val ebooksDir: String by lazy {
        val manager = NSFileManager.defaultManager
        val path = "${userDirectory(NSApplicationSupportDirectory)}/ebooks"
        manager.createDirectoryAtPath(path, withIntermediateDirectories = true, attributes = null, error = null)
        NSURL.fileURLWithPath(path).setResourceValue(NSNumber(bool = true), forKey = NSURLIsExcludedFromBackupKey, error = null)
        // Downloads made before 2026-10-16 lived in Caches/ebooks: move them once. The database
        // rebases their stored paths on read (StoredFilePaths.kt).
        val oldPath = "${userDirectory(NSCachesDirectory)}/ebooks"
        manager.contentsOfDirectoryAtPath(oldPath, error = null).orEmpty().forEach { name ->
            if (!manager.fileExistsAtPath("$path/$name")) {
                manager.moveItemAtPath("$oldPath/$name", toPath = "$path/$name", error = null)
            }
        }
        path
    }

    private fun userDirectory(directory: NSSearchPathDirectory): String =
        NSSearchPathForDirectoriesInDomains(directory, NSUserDomainMask, true).firstOrNull() as? String ?: ""

    private val files = EbookFiles(FileSystem.SYSTEM, { ebooksDir.toPath() }, FileSystem.SYSTEM::openZip, IosBackgroundDownloads::download)

    actual suspend fun downloadEbook(
        ebookFilePath: String,
        bookUuid: String,
        bookType: BookType,
        serverId: String,
    ): AppResult<String> {
        val networkClient = networkClientFactory.createForServerId(serverId)
            ?: return Err(AppError.NotFoundError("Server not found: $serverId"))
        return files.downloadEbook(ebookFilePath, bookUuid, bookType, networkClient, recorder(serverId, bookUuid, bookType))
    }

    actual suspend fun downloadEbookWithProgress(
        ebookFilePath: String,
        bookUuid: String,
        bookType: BookType,
        serverId: String,
        onProgress: suspend (bytesDownloaded: Long, totalBytes: Long?) -> Unit,
    ): AppResult<String> {
        val networkClient = networkClientFactory.createForServerId(serverId)
            ?: return Err(AppError.NotFoundError("Server not found: $serverId"))
        return files.downloadEbookWithProgress(ebookFilePath, bookUuid, bookType, networkClient, recorder(serverId, bookUuid, bookType), onProgress)
    }

    // Every download is fingerprinted as it is written; the row and the link to a library book with the same file follow.
    private fun recorder(serverId: String, bookUuid: String, bookType: BookType): suspend (DownloadedFingerprint) -> Unit = { fingerprint ->
        fingerprints.record(serverId, bookUuid, bookType.value, fingerprint.algorithm, fingerprint.hash, fingerprint.size)
    }

    actual fun getCachedEbookPath(bookUuid: String, bookType: BookType): String? =
        files.getCachedEbookPath(bookUuid, bookType)

    actual fun isEbookCached(bookUuid: String, bookType: BookType): Boolean =
        files.isEbookCached(bookUuid, bookType)

    actual fun deleteEbookCache(bookUuid: String, bookType: BookType): Boolean =
        files.deleteEbookCache(bookUuid, bookType)
}

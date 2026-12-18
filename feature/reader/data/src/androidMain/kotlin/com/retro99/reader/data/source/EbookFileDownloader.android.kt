package com.retro99.reader.data.source

import android.content.Context
import com.github.michaelbull.result.Err
import com.retro99.base.result.AppError
import com.retro99.base.result.AppResult
import com.retro99.books.domain.CopyFingerprints
import com.retro99.books.domain.model.BookType
import com.retro99.server.api.ServerNetworkClientProvider
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single
import okio.FileSystem
import okio.Path.Companion.toOkioPath
import okio.openZip
import java.io.File

@Single
actual class EbookFileDownloader(
    @Provided private val context: Context,
    @Provided private val networkClientFactory: ServerNetworkClientProvider,
    @Provided private val fingerprints: CopyFingerprints,
) {

    private val files = EbookFiles(FileSystem.SYSTEM, { File(context.filesDir, "ebooks").toOkioPath() }, FileSystem.SYSTEM::openZip)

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

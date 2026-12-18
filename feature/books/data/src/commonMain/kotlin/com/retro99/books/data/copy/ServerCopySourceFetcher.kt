package com.retro99.books.data.copy

import com.github.michaelbull.result.Err
import com.github.michaelbull.result.Ok
import com.github.michaelbull.result.getError
import com.retro99.base.result.AppError
import com.retro99.base.result.AppResult
import com.retro99.books.data.transfer.BookFileTransferFileStore
import com.retro99.books.domain.copy.CopyRequest
import com.retro99.books.domain.copy.CopySourceFetcher
import com.retro99.server.api.ServerNetworkClientProvider
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlin.coroutines.cancellation.CancellationException
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

/**
 * Downloads a Storyteller or Audiobookshelf book with the same request the reader sends, into
 * the backup engine's staging folder: never the reader's download cache. Works wherever the
 * server's network client and the transfer file store do (Android, iPhone, web).
 */
@Single(binds = [CopySourceFetcher::class])
class ServerCopySourceFetcher(
    @Provided private val networkClients: ServerNetworkClientProvider,
    private val files: BookFileTransferFileStore,
) : CopySourceFetcher {
    // The import only recognizes a file ending in ".epub".
    override fun stagingPath(jobId: String): String = files.stagingPath("copy_$jobId").removeSuffix(".part") + ".epub"

    override suspend fun exists(path: String): Boolean = files.exists(path)

    override suspend fun fetch(request: CopyRequest, destinationPath: String): AppResult<Long> {
        // Several files ("a|b") are an audiobook's tracks; the copy takes one EPUB.
        if ('|' in request.sourceFilePath) return Err(AppError.NotFoundError("Not a single book file"))
        val client = networkClients.createForServerId(request.sourceServerId)
            ?: return Err(AppError.NotFoundError("Server not found: ${request.sourceServerId}"))
        val (path, query) = request.sourceFilePath.splitQuery()
        var done = false
        return try {
            val downloaded = client.downloadFileToPath(
                path = path,
                destinationPath = destinationPath,
                queryBuilder = { query.forEach { (key, value) -> key to value } },
            )
            downloaded.getError()?.let { error -> return Err(error) }
            finishDownloadedFile(destinationPath)
            done = true
            Ok(files.size(destinationPath))
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: Exception) {
            Err(AppError.UnknownError(exception))
        } finally {
            // A half download is never imported: the job downloads again from zero.
            if (!done) withContext(NonCancellable) { files.delete(destinationPath) }
        }
    }

    override suspend fun delete(path: String) {
        files.delete(path)
    }
}

/** "path?a=1&b=2" as the reader splits it (DownloadPathExt.kt). */
private fun String.splitQuery(): Pair<String, List<Pair<String, String>>> {
    val path = substringBefore('?')
    val query = substringAfter('?', missingDelimiterValue = "").split('&').filter { it.isNotEmpty() }
        .map { pair -> pair.substringBefore('=') to pair.substringAfter('=', missingDelimiterValue = "") }
    return path to query
}

@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package com.retro99.reader.data.source

import com.github.michaelbull.result.Err
import com.github.michaelbull.result.Ok
import com.retro99.base.file.encodeFileNameSegment
import com.retro99.base.result.AppError
import com.retro99.base.result.AppResult
import com.retro99.books.data.CONTENT_HASH_ALGORITHM
import com.retro99.books.data.hashesAsOneFile
import com.retro99.books.domain.CopyFingerprints
import com.retro99.books.domain.model.BookType
import com.retro99.server.api.ServerNetworkClientProvider
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.await
import kotlinx.coroutines.withContext
import kotlin.coroutines.cancellation.CancellationException
import kotlin.js.Promise
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

// A server book on web is kept in the browser's book store (book-import.mjs), as a Parrot Cloud
// download is: the answer is staged there in pieces (lib/network's Platform.wasmJs.kt), then
// unpacked into the book's cache, and its path is linked to the book. The reader opens the path
// through that link (parrotReader.files); the link survives a reload as a marker in the cache.
private fun jsFinishStaged(path: String): Promise<JsAny?> = js("globalThis.parrotBooks.finishStaged(path)")
private fun jsManifest(path: String): String? = js("globalThis.parrotBooks.manifestOf(path)")
private fun jsRemember(path: String, manifest: String): Promise<JsAny?> = js("globalThis.parrotBooks.remember(path, manifest)")
private fun jsForget(path: String): Promise<JsAny?> = js("globalThis.parrotBooks.forget(path)")
private fun jsUnstage(path: String) { js("globalThis.parrotBooks.unstage(path)") }

@Single
actual class EbookFileDownloader(
    @Provided private val networkClientFactory: ServerNetworkClientProvider,
    @Provided private val fingerprints: CopyFingerprints,
) {
    actual suspend fun downloadEbook(
        ebookFilePath: String,
        bookUuid: String,
        bookType: BookType,
        serverId: String,
    ): AppResult<String> = downloadEbookWithProgress(ebookFilePath, bookUuid, bookType, serverId) { _, _ -> }

    actual suspend fun downloadEbookWithProgress(
        ebookFilePath: String,
        bookUuid: String,
        bookType: BookType,
        serverId: String,
        onProgress: suspend (bytesDownloaded: Long, totalBytes: Long?) -> Unit,
    ): AppResult<String> {
        if (ebookFilePath.isMultiFileDownload()) return Err(AppError.NotFoundError("Audiobooks are not available on web"))
        val networkClient = networkClientFactory.createForServerId(serverId)
            ?: return Err(AppError.NotFoundError("Server not found: $serverId"))
        val path = bookPath(bookUuid, bookType)
        val (urlPath, queryParams) = ebookFilePath.parseDownloadPath()
        var done = false
        // The writer hashes the pieces it stages (the browser's book store keeps no file to read back).
        val tap = HashingDownloadTap()
        return try {
            val downloaded = networkClient.downloadFileToPathWithProgress(
                path = urlPath,
                destinationPath = path,
                onProgress = onProgress,
                queryBuilder = { queryParams.forEach { (k, v) -> k to v } },
                tap = tap,
            )
            if (downloaded.isErr) return downloaded
            jsFinishStaged(path).await<JsAny?>()
            val manifest = jsManifest(path) ?: return Err(AppError.NotFoundError("The server sent an empty file"))
            jsRemember(path, manifest).await<JsAny?>()
            done = true
            // The book is saved; a fingerprint that cannot be kept is taken at the next download.
            // A one-file audiobook zip is not hashed as the tracks (tracks-sha-256-v1) here, so it records nothing.
            if (hashesAsOneFile(bookType.value)) runCatching { fingerprints.record(serverId, bookUuid, bookType.value, CONTENT_HASH_ALGORITHM, tap.hash(), tap.size) }
                .onFailure { if (it is CancellationException) throw it }
            Ok(path)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Err(AppError.UnknownError(e))
        } finally {
            // A failed or cancelled download leaves nothing behind: the pieces and any half link.
            if (!done) withContext(NonCancellable) { forget(path) }
        }
    }

    actual fun getCachedEbookPath(bookUuid: String, bookType: BookType): String? =
        bookPath(bookUuid, bookType).takeIf { jsManifest(it) != null }

    actual fun isEbookCached(bookUuid: String, bookType: BookType): Boolean = getCachedEbookPath(bookUuid, bookType) != null

    actual fun deleteEbookCache(bookUuid: String, bookType: BookType): Boolean {
        val path = bookPath(bookUuid, bookType)
        jsUnstage(path)
        jsForget(path) // the book's cache goes with its last path; not waited for (this call cannot wait)
        return true
    }

    private suspend fun forget(path: String) {
        jsUnstage(path)
        jsForget(path).await<JsAny?>()
    }

    // As Android names its file; the folder is only a name here.
    private fun bookPath(bookUuid: String, bookType: BookType): String =
        "/ebooks/${bookUuid.encodeFileNameSegment()}_${bookType.value}.epub"
}

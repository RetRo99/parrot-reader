package com.retro99.books.data.copy

import com.github.michaelbull.result.Err
import com.github.michaelbull.result.Ok
import com.retro99.base.result.AppError
import com.retro99.base.result.AppResult
import com.retro99.books.data.transfer.BookFileTransferFileStore
import com.retro99.books.domain.copy.CopyRequest
import com.retro99.books.domain.model.links.CopyKey
import com.retro99.books.domain.model.links.CopySource
import com.retro99.server.api.ServerConfig
import com.retro99.server.api.ServerNetworkClient
import com.retro99.server.api.ServerNetworkClientProvider
import io.ktor.http.HeadersBuilder
import io.ktor.util.reflect.TypeInfo
import kotlinx.coroutines.test.runTest
import retro99.network.api.QueryParamsScope
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class ServerCopySourceFetcherTest {
    private val files = MemoryFileStore()
    private val client = FakeClient(files)
    private val fetcher = ServerCopySourceFetcher(FakeProvider(mapOf("story" to client)), files)

    @Test
    fun theSourceFileIsDownloadedFromItsServerToTheStagingPath() = runTest {
        val staging = fetcher.stagingPath("job-1")

        val size = fetcher.fetch(request(path = "/api/v2/books/b1/files?format=readaloud"), staging)

        assertEquals(Ok(7L), size)
        assertEquals("/api/v2/books/b1/files", client.lastPath)
        assertEquals(mapOf<String, Any?>("format" to "readaloud"), client.lastQuery)
        assertEquals(staging, client.lastDestination)
        assertTrue(fetcher.exists(staging))
    }

    @Test
    fun theStagingPathIsAnEpubOfItsOwnPerJobOutsideTheReaderCache() {
        val first = fetcher.stagingPath("job-1")

        assertTrue(first.endsWith(".epub"))
        assertTrue(first.startsWith("/transfers/"))
        assertNotEquals(first, fetcher.stagingPath("job-2"))
    }

    @Test
    fun aServerThatIsNotOnThisDeviceFailsWithoutWriting() = runTest {
        val staging = fetcher.stagingPath("job-1")

        val result = fetcher.fetch(request(serverId = "gone"), staging)

        assertTrue(result.isErr)
        assertFalse(fetcher.exists(staging))
    }

    @Test
    fun aFailedDownloadLeavesNoPartialFile() = runTest {
        client.failAfterWriting = true
        val staging = fetcher.stagingPath("job-1")

        val result = fetcher.fetch(request(), staging)

        assertTrue(result.isErr)
        assertFalse(fetcher.exists(staging))
    }

    @Test
    fun aSeveralFileSourceIsRefused() = runTest {
        val result = fetcher.fetch(request(path = "/a.mp3|/b.mp3"), fetcher.stagingPath("job-1"))

        assertTrue(result.isErr)
        assertEquals(null, client.lastPath)
    }

    @Test
    fun deleteRemovesTheStagedFile() = runTest {
        val staging = fetcher.stagingPath("job-1")
        fetcher.fetch(request(), staging)

        fetcher.delete(staging)

        assertFalse(fetcher.exists(staging))
    }

    private fun request(serverId: String = "story", path: String = "/api/v2/books/b1/files") = CopyRequest(
        source = CopyKey(CopySource.Storyteller, "b1"),
        sourceServerId = serverId,
        sourceFilePath = path,
        mediaType = "ebook",
        title = "Book",
        sizeBytes = null,
        localProfileId = "p1",
    )
}

private class FakeProvider(private val clients: Map<String, ServerNetworkClient>) : ServerNetworkClientProvider {
    override fun create(serverConfig: ServerConfig): ServerNetworkClient = error("not used")

    override suspend fun createForServerId(serverId: String): ServerNetworkClient? = clients[serverId]
}

private class MemoryFileStore : BookFileTransferFileStore {
    val contents = mutableMapOf<String, ByteArray>()

    override fun stagingPath(transferId: String): String = "/transfers/$transferId.part"
    override fun libraryFilePath(libraryBookId: String, mediaType: String, extension: String): String = "/library/$libraryBookId"
    override suspend fun exists(path: String): Boolean = path in contents
    override suspend fun size(path: String): Long = contents[path]?.size?.toLong() ?: 0L
    override fun contentHash(path: String): String = error("not used")
    override suspend fun truncate(path: String) = error("not used")
    override suspend fun write(path: String, offset: Long, bytes: ByteArray) = error("not used")
    override suspend fun moveToImportedStore(stagingPath: String, destinationPath: String) = error("not used")
    override fun coverPath(libraryBookId: String): String = error("not used")
    override suspend fun writeCover(libraryBookId: String, bytes: ByteArray): String = error("not used")
    override suspend fun delete(path: String): Boolean {
        contents.remove(path)
        return true
    }
}

private class FakeClient(private val files: MemoryFileStore) : ServerNetworkClient {
    override val serverId = "story"
    override val baseUrl = "https://story.example"
    var lastPath: String? = null
    var lastQuery: Map<String, Any?>? = null
    var lastDestination: String? = null
    var failAfterWriting = false

    override suspend fun downloadFileToPath(
        path: String,
        destinationPath: String,
        queryBuilder: QueryParamsScope.() -> Unit,
        headers: HeadersBuilder.() -> Unit,
        tap: retro99.network.api.DownloadTap?,
    ): AppResult<String> {
        lastPath = path
        lastQuery = QueryParamsScope().apply(queryBuilder).params.toMap()
        lastDestination = destinationPath
        files.contents[destinationPath] = "epubpk!".encodeToByteArray()
        return if (failAfterWriting) Err(AppError.NotFoundError("connection lost")) else Ok(destinationPath)
    }

    override suspend fun downloadFileToPathWithProgress(
        path: String,
        destinationPath: String,
        onProgress: suspend (bytesDownloaded: Long, totalBytes: Long?) -> Unit,
        queryBuilder: QueryParamsScope.() -> Unit,
        headers: HeadersBuilder.() -> Unit,
        tap: retro99.network.api.DownloadTap?,
    ): AppResult<String> = error("not used")

    override suspend fun downloadFile(
        path: String,
        queryBuilder: QueryParamsScope.() -> Unit,
        headers: HeadersBuilder.() -> Unit,
    ): AppResult<ByteArray> = error("not used")

    override suspend fun <T> getWithTypeInfo(
        path: String,
        typeInfo: TypeInfo,
        queryBuilder: QueryParamsScope.() -> Unit,
        headers: HeadersBuilder.() -> Unit,
    ): AppResult<T> = error("not used")

    override suspend fun <T> postWithTypeInfo(
        path: String,
        typeInfo: TypeInfo,
        body: Any?,
        queryBuilder: QueryParamsScope.() -> Unit,
        headers: HeadersBuilder.() -> Unit,
    ): AppResult<T> = error("not used")

    override suspend fun <T> patchWithTypeInfo(
        path: String,
        typeInfo: TypeInfo,
        body: Any?,
        queryBuilder: QueryParamsScope.() -> Unit,
        headers: HeadersBuilder.() -> Unit,
    ): AppResult<T> = error("not used")

    override suspend fun <T> deleteWithTypeInfo(
        path: String,
        typeInfo: TypeInfo,
        body: Any?,
        queryBuilder: QueryParamsScope.() -> Unit,
        headers: HeadersBuilder.() -> Unit,
    ): AppResult<T> = error("not used")

    override suspend fun <T> postFormWithTypeInfo(
        path: String,
        typeInfo: TypeInfo,
        formData: Map<String, String>,
        queryBuilder: QueryParamsScope.() -> Unit,
        headers: HeadersBuilder.() -> Unit,
    ): AppResult<T> = error("not used")

    override fun close() = Unit
}

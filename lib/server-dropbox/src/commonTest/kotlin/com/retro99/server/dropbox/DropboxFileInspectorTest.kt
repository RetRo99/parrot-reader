package com.retro99.server.dropbox

import com.github.michaelbull.result.Ok
import com.retro99.analytics.api.Analytics
import com.retro99.analytics.api.AnalyticsEvent
import com.github.michaelbull.result.getError
import com.retro99.base.result.AppError
import com.retro99.base.result.AppResult
import com.retro99.epub.api.ComicBook
import com.retro99.epub.api.EpubFileCheck
import com.retro99.epub.api.EpubFileChecker
import com.retro99.epub.api.EpubFileProblem
import com.retro99.epub.api.FileHead
import com.retro99.network.implementation.HttpClientProvider
import com.retro99.network.implementation.ServerHttpClientFactory
import com.retro99.network.implementation.ServerNetworkClientBuilder
import com.retro99.base.server.ServerType
import com.retro99.server.api.ServerConfig
import com.retro99.server.api.ServerNetworkClient
import io.ktor.client.engine.HttpClientEngineFactory
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockEngineConfig
import io.ktor.client.engine.mock.respond
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import retro99.network.api.QueryParamsScope
import io.ktor.http.HeadersBuilder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

private class FakeChecker(
    var head: FileHead? = null,
    var check: EpubFileCheck = EpubFileCheck.Valid,
    var comic: ComicBook? = null,
) : EpubFileChecker {
    override suspend fun check(filePath: String) = check
    override suspend fun readHead(filePath: String, maxBytes: Int) = head
    override suspend fun readComic(filePath: String) = comic
}

private object NoopAnalytics : Analytics {
    @Deprecated("test", level = DeprecationLevel.HIDDEN)
    override fun logException(throwable: Throwable, message: String?) = Unit
    override fun logEvent(event: AnalyticsEvent) = Unit
    override fun setUserId(userId: String?) = Unit
}

private val ZIP = byteArrayOf(0x50, 0x4B, 3, 4)
private val PDF = "%PDF-1.7".encodeToByteArray()

class DropboxFileInspectorTest {
    private fun inspector(checker: FakeChecker) = DropboxFileInspector(checker)

    @Test
    fun `a valid EPUB passes`() = runTest {
        assertNull(inspector(FakeChecker(FileHead(ZIP, listOf("mimetype")))).problem("/x"))
    }

    @Test
    fun `an EPUB with encrypted content is protected`() = runTest {
        val problem = inspector(FakeChecker(FileHead(ZIP, listOf("mimetype")), EpubFileCheck.Protected)).problem("/x")!!
        assertEquals(DropboxFileProblem.Kind.Protected, problem.kind)
        assertTrue(problem.message!!.contains("protected"))
    }

    @Test
    fun `a web page saved as a book is broken`() = runTest {
        val head = FileHead("<html>".encodeToByteArray(), null)
        assertEquals(DropboxFileProblem.Kind.Broken, inspector(FakeChecker(head)).problem("/x")!!.kind)
    }

    @Test
    fun `a file that cannot be read is broken`() = runTest {
        assertEquals(DropboxFileProblem.Kind.Broken, inspector(FakeChecker(null)).problem("/x")!!.kind)
    }

    @Test
    fun `a PDF passes on its head`() = runTest {
        assertNull(inspector(FakeChecker(FileHead(PDF, null))).problem("/x"))
    }

    @Test
    fun `an EPUB the strict archive check rejects but the reader opens passes`() = runTest {
        val names = listOf("OEBPS/content.opf", "META-INF/container.xml", "mimetype")
        val strict = EpubFileCheck.NotAnEpub(EpubFileProblem.MimetypeNotFirst)
        assertNull(inspector(FakeChecker(FileHead(ZIP, names), strict)).problem("/x"))
    }

    @Test
    fun `a PDF with junk before the header passes`() = runTest {
        val head = FileHead("junk\r\n".encodeToByteArray() + PDF, null)
        assertNull(inspector(FakeChecker(head)).problem("/x"))
    }

    @Test
    fun `a CBZ passes when it reads as a comic and is broken when it does not`() = runTest {
        val notEpub = EpubFileCheck.NotAnEpub(EpubFileProblem.NoContainer)
        val comic = ComicBook(listOf("1.png"), null, null, null, null, false, null)
        assertNull(inspector(FakeChecker(FileHead(ZIP, listOf("1.png")), notEpub, comic)).problem("/x"))
        assertEquals(
            DropboxFileProblem.Kind.Broken,
            inspector(FakeChecker(FileHead(ZIP, listOf("1.png")), notEpub, null)).problem("/x")!!.kind,
        )
    }

    // ---- in the download client: nothing bad reaches the downloader's final name

    private object Inner {
        val engine = object : HttpClientEngineFactory<MockEngineConfig> {
            override fun create(block: MockEngineConfig.() -> Unit) =
                MockEngine(MockEngineConfig().apply { addHandler { respond("") }; block() })
        }
    }

    private val config = ServerConfig("srv", "Dropbox", ServerType.Dropbox, "https://content.dropboxapi.com", 0L, instanceIds = listOf("dbid:acct"))

    private class Downloading(private val real: ServerNetworkClient, private val result: AppResult<String>) :
        ServerNetworkClient by real {
        override suspend fun downloadFileToPathWithProgress(
            path: String, destinationPath: String, onProgress: suspend (Long, Long?) -> Unit,
            queryBuilder: QueryParamsScope.() -> Unit, headers: HeadersBuilder.() -> Unit, tap: retro99.network.api.DownloadTap?,
        ) = result
    }

    private fun client(checker: FakeChecker, result: AppResult<String> = Ok("/part")): ServerNetworkClient {
        val real = DropboxNetworkClientFactory(
            ServerNetworkClientBuilder(ServerHttpClientFactory(HttpClientProvider(Inner.engine, Json, com.retro99.server.api.NoServerAccess)), NoopAnalytics, com.retro99.server.api.NoServerAccess),
            DropboxAccessTokens { "AT" },
            DropboxFileInspector(checker),
        ).create(config)
        return ReadOnlyDropboxClient(Downloading(real, result), DropboxFileInspector(checker))
    }

    @Test
    fun `a protected download fails with a clear message and the error names no file`() = runTest {
        val error = client(FakeChecker(FileHead(ZIP, listOf("mimetype")), EpubFileCheck.Protected))
            .downloadFileToPathWithProgress("2/files/download", "/part", { _, _ -> }, { "arg" to """{"path":"id:A1"}""" })
            .getError()!!
        val problem = assertIs<AppError.UnknownError>(error).throwable
        assertEquals(DropboxFileProblem.Kind.Protected, assertIs<DropboxFileProblem>(problem).kind)
        assertFalse(error.toString().contains("A1"))
    }

    @Test
    fun `a good download passes through`() = runTest {
        val result = client(FakeChecker(FileHead(PDF, null)))
            .downloadFileToPathWithProgress("2/files/download", "/part", { _, _ -> }, { "arg" to """{"path":"id:A1"}""" })
        assertEquals(Ok("/part"), result)
    }
}

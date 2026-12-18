package com.retro99.server.audiobookshelf

import com.github.michaelbull.result.get
import com.github.michaelbull.result.getError
import com.retro99.analytics.api.Analytics
import com.retro99.analytics.api.AnalyticsEvent
import com.retro99.cloud.implementation.transfer.TusLocalFileSource
import com.retro99.network.implementation.KtorNetworkClient
import com.retro99.server.api.AudiobookshelfUploadFailure
import com.retro99.server.api.AudiobookshelfUploadFile
import com.retro99.server.api.AudiobookshelfUploadFolder
import com.retro99.server.api.DetailsEditPermission
import com.retro99.server.api.ServerConfig
import com.retro99.server.api.ServerNetworkClient
import com.retro99.server.api.ServerNetworkClientProvider
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.plugins.auth.Auth
import io.ktor.client.plugins.auth.providers.BearerTokens
import io.ktor.client.plugins.auth.providers.bearer
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import io.ktor.utils.io.ByteChannel
import io.ktor.utils.io.readAvailable
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import retro99.network.api.NetworkClient
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** R3: the Audiobookshelf uploader against a fake ABS 2.37.1 (MiscController, FileSystemController). */
class AudiobookshelfMultipartBookUploaderTest {
    private val base = "http://abs.test"
    private val server = FakeAbs()
    private val files = FakeFiles()
    private val uploader = AudiobookshelfMultipartBookUploader(
        files = files,
        networkClients = object : ServerNetworkClientProvider {
            override fun create(serverConfig: ServerConfig): ServerNetworkClient = error("unused")
            override suspend fun createForServerId(serverId: String): ServerNetworkClient? =
                if (serverId == "abs-1") networkClient() else null
        },
    )
    private val folder = AudiobookshelfUploadFolder("lib-b", "fol-1", "/audiobooks")

    private fun networkClient(): ServerNetworkClient {
        // As ServerHttpClientFactory: JSON and the bearer on every request.
        val http = HttpClient(MockEngine { request -> server.handle(this, request) }) {
            install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) }
            install(Auth) { bearer { sendWithoutRequest { true }; loadTokens { BearerTokens("abs-token", "") } } }
        }
        val ktor = KtorNetworkClient(http, { base }, NoAnalytics)
        return object : ServerNetworkClient, NetworkClient by ktor {
            override val serverId = "abs-1"
            override val baseUrl = base
        }
    }

    private suspend fun upload(size: Long = 1_000, maxBodyBytes: Long? = null, progress: MutableList<Long> = mutableListOf()) =
        files.add("/staging/a.epub", size).let {
            uploader.upload("abs-1", folder, "A Book", listOf("Ann Lee", "Bob Ray"),
                AudiobookshelfUploadFile("/staging/a.epub", "A Book.epub"), maxBodyBytes) { sent -> progress += sent }
        }

    @Test
    fun theFolderIsTheFirstBookLibraryAndItsFirstFolder() = runTest {
        assertEquals(AudiobookshelfUploadFolder("lib-b", "fol-1", "/audiobooks"), uploader.uploadFolder("abs-1").get())
    }

    @Test
    fun aServerWithNoBookLibraryHasNoFolder() = runTest {
        server.libraries = """{"libraries":[{"id":"lib-p","name":"P","mediaType":"podcast","folders":[{"id":"f","fullPath":"/p"}]}]}"""
        assertEquals(AudiobookshelfUploadFailure.NoLibrary, uploader.uploadFolder("abs-1").getError())
    }

    @Test
    fun pathexistsGetsTheRelativeFolderAndTheLibraryFoldersPath() = runTest {
        server.exists = true
        val exists = uploader.folderExists("abs-1", folder, "Ann Lee & Bob Ray/A Book").get()

        assertEquals(true, exists)
        val request = server.requests.single { it.path == "/api/filesystem/pathexists" }
        assertEquals("POST", request.method)
        assertEquals(
            Json.parseToJsonElement("""{"directory":"Ann Lee & Bob Ray/A Book","folderPath":"/audiobooks"}"""),
            Json.parseToJsonElement(request.body),
        )
        assertEquals("Bearer abs-token", request.authorization)
    }

    @Test
    fun theUploadSendsAbsFieldsInOrderThenTheFileWithTheBearer() = runTest {
        assertNull(upload())

        val request = server.requests.single { it.path == "/api/upload" }
        assertEquals("POST", request.method)
        assertEquals("Bearer abs-token", request.authorization)
        assertTrue(request.contentType.startsWith("multipart/form-data"), request.contentType)
        val names = Regex("""Content-Disposition: form-data; name="([^"]+)"(; filename="([^"]+)")?""")
            .findAll(request.body).map { match -> match.groupValues[1] + match.groupValues[2] }.toList()
        assertEquals(listOf("title", "author", "library", "folder", "0; filename=\"A Book.epub\""), names)
        fun field(name: String) = request.body.substringAfter("name=\"$name\"").substringAfter("\r\n\r\n").substringBefore("\r\n")
        assertEquals("A Book", field("title"))
        assertEquals("Ann Lee & Bob Ray", field("author"))
        assertEquals("lib-b", field("library"))
        assertEquals("fol-1", field("folder"))
        assertEquals(1_000, request.fileBytes)
    }

    @Test
    fun aFileLargerThanTheMemoryBoundStreamsThroughInSmallReads() = runTest {
        val progress = mutableListOf<Long>()
        assertNull(upload(size = 40L * 1024 * 1024, progress = progress))

        assertEquals(40L * 1024 * 1024, server.requests.single { it.path == "/api/upload" }.fileBytes)
        assertTrue(files.largestRead in 1..(64 * 1024), "each read is at most 64 KiB, was ${files.largestRead}")
        assertEquals(40L * 1024 * 1024, progress.last())
    }

    @Test
    fun aBodyOverTheCapIsRefusedBeforeSending() = runTest {
        assertEquals(AudiobookshelfUploadFailure.TooBig, upload(size = 16L * 1024 * 1024, maxBodyBytes = 16L * 1024 * 1024))
        assertTrue(server.requests.none { it.path == "/api/upload" })
    }

    @Test
    fun refusalsAndAMissingFileHaveTheirCauses() = runTest {
        server.uploadStatus = HttpStatusCode.Forbidden
        assertEquals(AudiobookshelfUploadFailure.NoPermission, upload())
        server.uploadStatus = HttpStatusCode.InternalServerError
        assertEquals(AudiobookshelfUploadFailure.Failed, upload())
        assertEquals(
            AudiobookshelfUploadFailure.FileMissing,
            uploader.upload("abs-1", folder, "A Book", emptyList(), AudiobookshelfUploadFile("/staging/none.epub", "x.epub"), null) {},
        )
    }

    @Test
    fun cancellingAbortsTheRequest() = runTest {
        server.uploadHangs = true
        files.add("/staging/a.epub", 1_000)
        coroutineScope {
            val upload = launch {
                uploader.upload("abs-1", folder, "A Book", emptyList(), AudiobookshelfUploadFile("/staging/a.epub", "A Book.epub"), null) {}
            }
            // Real time: the fake engine answers on its own dispatcher, not the test's virtual clock.
            val reached = withContext(Dispatchers.Default) { withTimeoutOrNull(5_000) { server.uploadReached.await() } } != null
            upload.cancel()
            assertTrue(reached, "the request never reached the server")
        }
        // cancel() returns before the engine's handler sees it (QA-BUG-1188): wait for the abort itself, in real time.
        val aborted = withContext(Dispatchers.Default) { withTimeoutOrNull(5_000) { server.uploadAborted.await() } } != null
        assertTrue(aborted, "the request was not aborted")
    }

    @Test
    fun theItemIsFoundByItsExactFolderOnly() = runTest {
        server.items = """{"results":[
            {"id":"other-folder","libraryId":"lib-b","folderId":"fol-2","relPath":"Ann Lee/A Book"},
            {"id":"similar","libraryId":"lib-b","folderId":"fol-1","relPath":"Ann Lee/A Book 2"},
            {"id":"the-one","libraryId":"lib-b","folderId":"fol-1","relPath":"Ann Lee/A Book"}
        ]}"""

        assertEquals("the-one", uploader.findItem("abs-1", "lib-b", "fol-1", "Ann Lee/A Book").get())
        assertEquals(null, uploader.findItem("abs-1", "lib-b", "fol-1", "Ann Lee/A Boo").get())
        val list = server.requests.last { it.path == "/api/libraries/lib-b/items" }
        assertEquals(mapOf("sort" to "addedAt", "desc" to "1", "limit" to "100"), list.query)
    }

    @Test
    fun uploadPermissionComesFromMe() = runTest {
        server.me = """{"type":"user","permissions":{"upload":false}}"""
        assertEquals(DetailsEditPermission.Missing, uploader.addPermission("abs-1"))
        server.me = """{"type":"user","permissions":{"upload":true}}"""
        assertEquals(DetailsEditPermission.Allowed, uploader.addPermission("abs-1"))
        server.me = """{"type":"root"}"""
        assertEquals(DetailsEditPermission.Allowed, uploader.addPermission("abs-1"))
    }

    private class Seen(
        val method: String,
        val path: String,
        val query: Map<String, String>,
        val authorization: String?,
        val contentType: String,
        val body: String,
        val fileBytes: Long,
    )

    private class FakeAbs {
        var libraries = """{"libraries":[
            {"id":"lib-p","name":"Podcasts","mediaType":"podcast","folders":[{"id":"fp","fullPath":"/podcasts"}]},
            {"id":"lib-b","name":"Books","mediaType":"book","folders":[{"id":"fol-1","fullPath":"/audiobooks"},{"id":"fol-2","fullPath":"/more"}]}
        ]}"""
        var items = """{"results":[]}"""
        var me = """{"type":"user","permissions":{"upload":true}}"""
        var exists = false
        var uploadStatus = HttpStatusCode.OK
        var uploadHangs = false
        val uploadReached = CompletableDeferred<Unit>()
        val uploadAborted = CompletableDeferred<Unit>()
        val requests = mutableListOf<Seen>()

        suspend fun handle(scope: MockRequestHandleScope, request: HttpRequestData): HttpResponseData {
            val path = request.url.encodedPath
            val query = request.url.parameters.entries().associate { (key, values) -> key to values.first() }
            val auth = request.headers[HttpHeaders.Authorization]
            val type = request.body.contentType?.toString().orEmpty()
            if (path == "/api/upload") {
                if (uploadHangs) {
                    uploadReached.complete(Unit)
                    try {
                        awaitCancellation()
                    } finally {
                        uploadAborted.complete(Unit)
                    }
                }
                val (head, fileBytes) = readUpload(request.body)
                requests += Seen(request.method.value, path, query, auth, type, head, fileBytes)
                return scope.respond("OK", uploadStatus)
            }
            val body = request.body.toByteArray().decodeToString()
            requests += Seen(request.method.value, path, query, auth, type, body, 0)
            val json = headersOf(HttpHeaders.ContentType, "application/json")
            return when (path) {
                "/api/libraries" -> scope.respond(libraries, headers = json)
                "/api/libraries/lib-b/items" -> scope.respond(items, headers = json)
                "/api/filesystem/pathexists" -> scope.respond("""{"exists":$exists}""", headers = json)
                "/api/me" -> scope.respond(me, headers = json)
                else -> scope.respond("", HttpStatusCode.NotFound)
            }
        }

        /** The body's text up to the file's bytes, and how many bytes the file part held; never the whole body in memory. */
        private suspend fun readUpload(content: OutgoingContent): Pair<String, Long> = coroutineScope {
            val channel = ByteChannel()
            launch {
                (content as OutgoingContent.WriteChannelContent).writeTo(channel)
                channel.flushAndClose()
            }
            val head = StringBuilder()
            var total = 0L
            var tail = ""
            val buffer = ByteArray(8 * 1024)
            while (true) {
                val read = channel.readAvailable(buffer)
                if (read < 0) break
                total += read
                if (head.length < 4_000) head.append(buffer.decodeToString(0, read))
                tail = (tail + buffer.decodeToString(0, read)).takeLast(200)
            }
            val text = head.toString()
            val start = text.indexOf("filename=").let { index -> text.indexOf("\r\n\r\n", index) + 4 }
            val boundaryTail = tail.length - tail.lastIndexOf("\r\n--")
            Pair(text.substring(0, start), total - start - boundaryTail)
        }
    }

    private class FakeFiles : TusLocalFileSource {
        private val sizes = mutableMapOf<String, Long>()
        var largestRead = 0

        fun add(path: String, size: Long) {
            sizes[path] = size
        }

        override suspend fun size(path: String): Long = sizes[path] ?: 0

        override suspend fun read(path: String, offset: Long, length: Int): ByteArray {
            largestRead = maxOf(largestRead, length)
            return ByteArray(minOf(length.toLong(), size(path) - offset).toInt()) { 'x'.code.toByte() }
        }
    }

    private object NoAnalytics : Analytics {
        @Deprecated("test", level = DeprecationLevel.HIDDEN)
        override fun logException(throwable: Throwable, message: String?) = Unit
        override fun logEvent(event: AnalyticsEvent) = Unit
        override fun setUserId(userId: String?) = Unit
    }
}

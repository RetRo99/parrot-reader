package com.retro99.server.storyteller

import com.retro99.analytics.api.Analytics
import com.retro99.analytics.api.AnalyticsEvent
import com.retro99.cloud.implementation.transfer.TusLocalFileSource
import com.retro99.cloud.implementation.transfer.TusUploadClient
import com.retro99.network.implementation.KtorNetworkClient
import com.retro99.server.api.ServerConfig
import com.retro99.server.api.ServerNetworkClient
import com.retro99.server.api.ServerNetworkClientProvider
import com.retro99.server.api.ServerTokenProvider
import com.retro99.server.api.DetailsEditPermission
import com.retro99.server.api.StorytellerUploadFailure
import com.retro99.server.api.StorytellerUploadFile
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.test.runTest
import kotlinx.io.IOException
import kotlinx.serialization.json.Json
import retro99.network.api.NetworkClient
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** R2 step 2: the Storyteller uploader against a fake @tus/server (web-v2.14.23 upload route). */
class StorytellerTusBookUploaderTest {

    private val base = "http://storyteller.test"
    private val server = FakeTusServer()
    private val files = FakeFiles()
    private val uploader = StorytellerTusBookUploader(
        tus = TusUploadClient(HttpClient(MockEngine { request -> server.handle(this, request) }), files),
        files = files,
        networkClients = object : ServerNetworkClientProvider {
            override fun create(serverConfig: ServerConfig): ServerNetworkClient = error("unused")
            override suspend fun createForServerId(serverId: String): ServerNetworkClient? =
                if (serverId == "st-1") networkClient() else null
        },
        tokens = object : ServerTokenProvider {
            override suspend fun getToken(serverId: String) = "st-token"
            override suspend fun refreshToken(serverId: String) = "st-token"
        },
    )

    private fun networkClient(): ServerNetworkClient {
        val http = HttpClient(MockEngine { request -> server.handle(this, request) }) {
            install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) }
        }
        val ktor = KtorNetworkClient(http, { base }, NoAnalytics)
        return object : ServerNetworkClient, NetworkClient by ktor {
            override val serverId = "st-1"
            override val baseUrl = base
        }
    }

    private suspend fun upload(
        file: StorytellerUploadFile,
        resumeUrl: String? = null,
        sessions: MutableList<String> = mutableListOf(),
        progress: MutableList<Long> = mutableListOf(),
    ) = uploader.upload("st-1", "new-uuid", file, resumeUrl, { url -> sessions += url }, { bytes -> progress += bytes })

    @Test
    fun `an EPUB is created with Storyteller's metadata keys and sent with the bearer on every request`() = runTest {
        files.add("/staging/a.epub", 1_000)
        val sessions = mutableListOf<String>()

        val failure = upload(StorytellerUploadFile("/staging/a.epub", "A Book.epub", "ebook"), sessions = sessions)

        assertNull(failure)
        val create = server.requests.first()
        assertEquals(HttpMethod.Post, create.method)
        assertEquals("/api/v2/books/upload", create.url.encodedPath)
        assertEquals("1000", create.headers["Upload-Length"])
        assertEquals("1.0.0", create.headers["Tus-Resumable"])
        assertEquals(
            mapOf("bookUuid" to "new-uuid", "filename" to "A Book.epub", "filetype" to "application/epub+zip"),
            server.uploads.values.single().metadata,
        )
        assertTrue(server.requests.all { request -> request.headers[HttpHeaders.Authorization] == "Bearer st-token" })
        assertEquals(1_000, server.uploads.values.single().received)
        assertEquals(listOf("$base/api/v2/books/upload/1"), sessions)
    }

    @Test
    fun `a big file goes in 6 MiB chunks read from disk and never over the web connector's 16 MiB`() = runTest {
        val size = 20L * MIB
        files.add("/staging/a.epub", size)
        val progress = mutableListOf<Long>()

        assertNull(upload(StorytellerUploadFile("/staging/a.epub", "A.epub", "ebook"), progress = progress))

        assertEquals(listOf(6 * MIB, 6 * MIB, 6 * MIB, 2 * MIB), server.patchSizes)
        assertTrue(server.patchSizes.all { chunk -> chunk <= 16 * MIB })
        assertTrue(files.reads.all { length -> length <= 6 * MIB }, "the file is read a chunk at a time")
        assertEquals(size, progress.last())
        assertEquals(size, server.uploads.values.single().received)
    }

    @Test
    fun `an upload stopped after chunk 2 of 4 resumes from the server's offset`() = runTest {
        val size = 24L * MIB
        files.add("/staging/a.epub", size)
        val url = server.seed(length = size, offset = 12L * MIB)

        assertNull(upload(StorytellerUploadFile("/staging/a.epub", "A.epub", "ebook"), resumeUrl = url))

        assertEquals(listOf(HttpMethod.Head, HttpMethod.Patch, HttpMethod.Patch), server.requests.map { it.method })
        assertEquals(listOf("12582912", "18874368"), server.requests.drop(1).map { it.headers["Upload-Offset"] })
        assertEquals(size, server.uploads.getValue(url).received)
    }

    @Test
    fun `a stored upload the server no longer has starts over`() = runTest {
        files.add("/staging/a.epub", 10)

        assertNull(upload(StorytellerUploadFile("/staging/a.epub", "A.epub", "ebook"), resumeUrl = "$base/api/v2/books/upload/gone"))

        assertEquals(listOf(HttpMethod.Head, HttpMethod.Post, HttpMethod.Patch), server.requests.map { it.method })
    }

    @Test
    fun `a stored upload address that answers 404 starts a new upload from byte 0 under the same bookUuid`() = runTest {
        files.add("/staging/a.epub", 10)
        val sessions = mutableListOf<String>()
        val progress = mutableListOf<Long>()
        val stored = "$base/api/v2/books/upload/gone"

        assertNull(upload(StorytellerUploadFile("/staging/a.epub", "A.epub", "ebook"), resumeUrl = stored, sessions, progress))

        assertEquals(listOf("$base/api/v2/books/upload/1"), sessions, "the new address, never the stored one")
        assertEquals(0L, progress.first())
        assertEquals(1, server.requests.count { it.method == HttpMethod.Post }, "exactly one new upload")
        assertEquals("new-uuid", server.uploads.values.single().metadata["bookUuid"])
        assertEquals(10, server.uploads.values.single().received)
    }

    @Test
    fun `a stored upload address the server still has is reported back and goes on from its offset`() = runTest {
        files.add("/staging/a.epub", 10L * MIB)
        val stored = server.seed(length = 10L * MIB, offset = 6L * MIB)
        val sessions = mutableListOf<String>()
        val progress = mutableListOf<Long>()

        assertNull(upload(StorytellerUploadFile("/staging/a.epub", "A.epub", "ebook"), resumeUrl = stored, sessions, progress))

        assertEquals(listOf(stored), sessions)
        assertEquals(6L * MIB, progress.first())
        assertTrue(server.requests.none { it.method == HttpMethod.Post }, "no new upload, so no second book")
        assertEquals(10L * MIB, server.uploads.getValue(stored).received)
    }

    @Test
    fun `audio files carry totalAudioFiles and a name from their first bytes`() = runTest {
        files.add("/staging/t_0.audio", 100, head = byteArrayOf(0, 0, 0, 0x20) + "ftypM4B ".encodeToByteArray())
        files.add("/staging/t_1.audio", 100, head = "ID3".encodeToByteArray())

        assertNull(upload(StorytellerUploadFile("/staging/t_0.audio", "A Book - 01.audio", "audiobook", totalAudioFiles = 2)))
        assertNull(upload(StorytellerUploadFile("/staging/t_1.audio", "A Book - 02.audio", "audiobook", totalAudioFiles = 2)))

        val (first, second) = server.uploads.values.map { upload -> upload.metadata }
        assertEquals(
            mapOf("bookUuid" to "new-uuid", "filename" to "A Book - 01.m4b", "filetype" to "audio/mp4", "totalAudioFiles" to "2"),
            first,
        )
        assertEquals("A Book - 02.mp3", second["filename"])
        assertEquals("audio/mpeg", second["filetype"])
        assertFalse(server.uploads.values.any { upload -> "totalFiles" in upload.metadata })
    }

    @Test
    fun `every byte was sent only when what is left fits in the last request`() = runTest {
        files.add("/staging/a.epub", 20L * MIB)
        val file = StorytellerUploadFile("/staging/a.epub", "A.epub", "ebook")

        // R2c E4: chunks of 6 MiB, so the last request carries the bytes after 18 MiB.
        assertTrue(uploader.sentEveryByte(file, uploadedBytes = 18L * MIB), "the last request went unanswered")
        assertTrue(uploader.sentEveryByte(file, uploadedBytes = 14L * MIB), "6 MiB or less was left")
        assertFalse(uploader.sentEveryByte(file, uploadedBytes = 6L * MIB), "a drop in the middle of the file")
        assertFalse(uploader.sentEveryByte(file, uploadedBytes = null), "nothing confirmed")
        assertFalse(uploader.sentEveryByte(StorytellerUploadFile("/staging/none.epub", "N.epub", "ebook"), 0), "no such file")
    }

    @Test
    fun `cancel deletes the tus upload with the bearer`() = runTest {
        val url = server.seed(length = 100, offset = 50)

        uploader.cancel("st-1", url)

        val delete = server.requests.single()
        assertEquals(HttpMethod.Delete, delete.method)
        assertEquals("Bearer st-token", delete.headers[HttpHeaders.Authorization])
        assertTrue(server.uploads.isEmpty())
    }

    @Test
    fun `an account without bookCreate gets NoPermission`() = runTest {
        files.add("/staging/a.epub", 10)
        server.forbidden = true

        assertEquals(StorytellerUploadFailure.NoPermission, upload(StorytellerUploadFile("/staging/a.epub", "A.epub", "ebook")))
    }

    @Test
    fun `a lost connection is Offline and a server this device no longer has too`() = runTest {
        files.add("/staging/a.epub", 10)
        server.offline = true

        assertEquals(StorytellerUploadFailure.Offline, upload(StorytellerUploadFile("/staging/a.epub", "A.epub", "ebook")))
        assertEquals(
            StorytellerUploadFailure.Offline,
            uploader.upload("gone", "u", StorytellerUploadFile("/staging/a.epub", "A.epub", "ebook"), null, {}, {}),
        )
    }

    @Test
    fun `a file that is not on the device is FileMissing and nothing is sent`() = runTest {
        assertEquals(StorytellerUploadFailure.FileMissing, upload(StorytellerUploadFile("/staging/none.epub", "A.epub", "ebook")))
        assertTrue(server.requests.isEmpty())
    }

    @Test
    fun `details after audio are one multipart PUT of title and authors`() = runTest {
        assertNull(uploader.saveDetails("st-1", "new-uuid", "A Book", listOf("Ann Lee")))

        val put = server.requests.single()
        assertEquals(HttpMethod.Put, put.method)
        assertEquals("/api/v2/books/new-uuid", put.url.encodedPath)
        val body = server.bodies.single()
        assertTrue("name=\"title\"" in body && "\"A Book\"" in body, body)
        assertTrue("name=\"authors\"" in body && "\"Ann Lee\"" in body, body)

        server.forbidden = true
        assertEquals(StorytellerUploadFailure.NoPermission, uploader.saveDetails("st-1", "new-uuid", "A Book", listOf("Ann Lee")))
        server.offline = true
        assertEquals(StorytellerUploadFailure.Offline, uploader.saveDetails("st-1", "new-uuid", "A Book", listOf("Ann Lee")))
    }

    @Test
    fun `whether the account can add books is bookCreate from GET api v2 user`() = runTest {
        server.user = """{"permissions":{"bookCreate":true,"bookUpdate":false}}"""
        assertEquals(DetailsEditPermission.Allowed, uploader.addPermission("st-1"))
        assertEquals("/api/v2/user", server.requests.last().url.encodedPath)

        server.user = """{"permissions":{"bookCreate":false,"bookUpdate":true}}"""
        assertEquals(DetailsEditPermission.Missing, uploader.addPermission("st-1"))

        server.offline = true
        assertEquals(DetailsEditPermission.Unknown, uploader.addPermission("st-1"))
        assertEquals(DetailsEditPermission.Unknown, uploader.addPermission("gone"))
    }

    private object NoAnalytics : Analytics {
        @Deprecated("test", level = DeprecationLevel.HIDDEN)
        override fun logException(throwable: Throwable, message: String?) = Unit
        override fun logEvent(event: AnalyticsEvent) = Unit
        override fun setUserId(userId: String?) = Unit
    }

    /** Files of [size] bytes made up on each read, so a big file never sits in memory. */
    private class FakeFiles : TusLocalFileSource {
        private val sizes = mutableMapOf<String, Long>()
        private val heads = mutableMapOf<String, ByteArray>()
        val reads = mutableListOf<Int>()

        fun add(path: String, size: Long, head: ByteArray = byteArrayOf()) {
            sizes[path] = size
            heads[path] = head
        }

        override suspend fun size(path: String): Long = sizes[path] ?: 0

        override suspend fun read(path: String, offset: Long, length: Int): ByteArray {
            reads += length
            val head = heads.getValue(path)
            val count = minOf(length.toLong(), sizes.getValue(path) - offset).toInt()
            return ByteArray(count) { i -> head.getOrElse((offset + i).toInt()) { 7 } }
        }
    }

    /** Behaves like @tus/server with a FileStore, behind Storyteller's bookCreate check. */
    private inner class FakeTusServer {
        inner class Upload(val length: Long, var received: Long, val metadata: Map<String, String>)

        val uploads = linkedMapOf<String, Upload>()
        val requests = mutableListOf<HttpRequestData>()
        val bodies = mutableListOf<String>()
        val patchSizes = mutableListOf<Long>()
        var forbidden = false
        var offline = false
        var user = "{}"
        private var next = 0

        fun seed(length: Long, offset: Long): String =
            "$base/api/v2/books/upload/${++next}".also { url -> uploads[url] = Upload(length, offset, emptyMap()) }

        suspend fun handle(scope: MockRequestHandleScope, request: HttpRequestData): HttpResponseData = with(scope) {
            if (offline) throw IOException("no route to host")
            requests += request
            if (forbidden) return respond("Forbidden", HttpStatusCode.Forbidden)
            val url = request.url.toString()
            when (request.method) {
                HttpMethod.Post -> {
                    val id = "$base/api/v2/books/upload/${++next}"
                    uploads[id] = Upload(request.headers["Upload-Length"]!!.toLong(), 0, metadataOf(request))
                    respond("", HttpStatusCode.Created, headersOf(HttpHeaders.Location, "/api/v2/books/upload/$next"))
                }
                HttpMethod.Head -> uploads[url]?.let { upload ->
                    respond(
                        "",
                        HttpStatusCode.OK,
                        headersOf("Upload-Offset" to listOf("${upload.received}"), "Upload-Length" to listOf("${upload.length}")),
                    )
                } ?: respond("", HttpStatusCode.NotFound)
                HttpMethod.Patch -> {
                    val upload = uploads[url] ?: return respond("", HttpStatusCode.NotFound)
                    if (request.headers["Upload-Offset"]?.toLong() != upload.received) return respond("", HttpStatusCode.Conflict)
                    val size = request.body.toByteArray().size.toLong()
                    patchSizes += size
                    upload.received += size
                    respond("", HttpStatusCode.NoContent, headersOf("Upload-Offset", "${upload.received}"))
                }
                HttpMethod.Delete -> {
                    uploads.remove(url)
                    respond("", HttpStatusCode.NoContent)
                }
                HttpMethod.Put -> {
                    bodies += request.body.toByteArray().decodeToString()
                    respond("{}", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
                }
                HttpMethod.Get -> respond(user, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
                else -> respond("", HttpStatusCode.MethodNotAllowed)
            }
        }

        private fun metadataOf(request: HttpRequestData): Map<String, String> =
            request.headers["Upload-Metadata"]!!.split(',').associate { pair ->
                val (key, value) = pair.split(' ')
                key to Base64.Default.decode(value).decodeToString()
            }
    }

    private companion object {
        const val MIB = 1024L * 1024
    }
}

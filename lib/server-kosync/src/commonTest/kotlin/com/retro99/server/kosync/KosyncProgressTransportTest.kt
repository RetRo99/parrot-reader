package com.retro99.server.kosync

import com.retro99.epub.api.ParrotToXPointerRung
import com.retro99.epub.api.XPointerRung
import com.retro99.sync.domain.ProgressKind
import com.retro99.sync.domain.ProgressMutation
import com.retro99.sync.domain.ProgressPushResult
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

private val AUTH = KosyncAuth("rok", "5f4dcc3b5aa765d61d8327deb882cf99")
private const val EPUB_DOC = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
private const val PDF_DOC = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"
private val DEVICE = KosyncDevice(name = "Parrot Android", id = "parrot-install-1")

private fun MockRequestHandleScope.json(status: HttpStatusCode, body: String): HttpResponseData =
    respond(body, status, headersOf(HttpHeaders.ContentType, "application/json"))

private class TransportRig(
    val converter: FakeConverter = FakeConverter(),
    books: Map<String, KosyncBook> = mapOf(EPUB_DOC to EPUB_BOOK, PDF_DOC to PDF_BOOK),
    handler: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData,
) {
    val requests = mutableListOf<HttpRequestData>()
    val transport = KosyncProgressTransport(
        api = KosyncApi(HttpClient(MockEngine { request -> requests += request; handler(request) }), "http://nas.home:17200"),
        auth = AUTH,
        books = { documentId -> books[documentId] },
        mapper = KosyncProgressMapper(converter),
        serverId = "kosync-1",
        device = DEVICE,
    )
}

private fun mutation(documentId: String, snapshot: com.retro99.sync.domain.ProgressSnapshot, kind: ProgressKind = ProgressKind.EBOOK, id: String = "m-1") = ProgressMutation(
    mutationId = id,
    entityId = "entity-$documentId",
    remoteBookId = documentId,
    libraryBookId = null,
    kind = kind,
    snapshot = snapshot,
    baseVersion = null,
    observedAt = null,
)

class KosyncProgressTransportTest {

    @Test
    fun `capabilities say one at a time with remote fetch and nothing else`() {
        val rig = TransportRig { json(HttpStatusCode.OK, "{}") }

        val capabilities = rig.transport.capabilities

        assertFalse(capabilities.supportsBatching)
        assertEquals(1, capabilities.maxBatchSize)
        assertFalse(capabilities.supportsConditionalWrites)
        assertFalse(capabilities.supportsIdempotency)
        assertFalse(capabilities.supportsChangeFeed)
        assertTrue(capabilities.supportsRemoteFetch)
    }

    @Test
    fun `there is no change feed`() = runTest {
        val rig = TransportRig { json(HttpStatusCode.OK, "{}") }

        assertFailsWith<UnsupportedOperationException> { rig.transport.fetchChanges(null, 10) }
    }

    // ---- pull ------------------------------------------------------------------

    @Test
    fun `fetch asks one GET per known document and maps an epub position`() = runTest {
        val rig = TransportRig(
            converter = FakeConverter(toParrotAnswer = placeAnswer("OEBPS/ch3.xhtml", 0.5, XPointerRung.Full)),
        ) { json(HttpStatusCode.OK, """{"device":"Kobo","document":"$EPUB_DOC","progress":"\/body\/DocFragment[3]\/body\/div\/p[2]\/text().10","timestamp":1794482771,"percentage":0.31,"device_id":"kobo-1"}""") }

        val found = rig.transport.fetchProgress(setOf(EPUB_DOC))

        assertEquals(listOf("GET http://nas.home:17200/syncs/progress/$EPUB_DOC"), rig.requests.map { "${it.method.value} ${it.url}" })
        val remote = found.getValue(EPUB_DOC)
        assertEquals(EPUB_DOC, remote.remoteBookId)
        assertEquals("book-1", remote.entityId)
        assertEquals("lib-1", remote.libraryBookId)
        assertEquals(ProgressKind.EBOOK, remote.kind)
        assertEquals("OEBPS/ch3.xhtml", remote.snapshot.locator?.href)
        assertEquals(0.5, remote.snapshot.progression)
        assertEquals(1794482771_000L, remote.snapshot.timestamp)
        assertEquals("1794482771:kobo-1", remote.marker)
        assertEquals("kosync:kobo-1", remote.sourceDevice?.id)
        assertEquals("Kobo", remote.sourceDevice?.name)
        assertNull(remote.version)
    }

    @Test
    fun `fetchPositions carries the rung and KOReader's percentage`() = runTest {
        val rig = TransportRig(
            converter = FakeConverter(toParrotAnswer = placeAnswer("OEBPS/ch3.xhtml", 0.0, XPointerRung.ChapterStart)),
        ) { json(HttpStatusCode.OK, """{"device":"Kobo","document":"$EPUB_DOC","progress":"/body/DocFragment[3]/body/zzz","timestamp":1794482771,"percentage":0.31,"device_id":"kobo-1"}""") }

        val pulled = rig.transport.fetchPositions(setOf(EPUB_DOC)).getValue(EPUB_DOC)

        assertEquals(XPointerRung.ChapterStart, pulled.rung)
        assertEquals(0.31, pulled.kosyncPercentage)
        assertEquals("/body/DocFragment[3]/body/zzz", pulled.raw.progress)
    }

    @Test
    fun `fetch maps a pdf page`() = runTest {
        val rig = TransportRig { json(HttpStatusCode.OK, """{"device":"Linux","document":"$PDF_DOC","progress":"3","timestamp":1794485105,"percentage":0.6,"device_id":"E820"}""") }

        val remote = rig.transport.fetchProgress(setOf(PDF_DOC)).getValue(PDF_DOC)

        assertEquals(3, remote.snapshot.position)
        assertEquals("book-2", remote.entityId)
    }

    @Test
    fun `fetch leaves out a document with nothing stored`() = runTest {
        val rig = TransportRig { json(HttpStatusCode.OK, "{}") }

        assertEquals(emptyMap(), rig.transport.fetchProgress(setOf(EPUB_DOC)))
    }

    @Test
    fun `fetch does not call the server for a document that is not a book here`() = runTest {
        val rig = TransportRig { json(HttpStatusCode.OK, "{}") }

        assertEquals(emptyMap(), rig.transport.fetchProgress(setOf("cccccccccccccccccccccccccccccccc")))
        assertEquals(0, rig.requests.size)
    }

    @Test
    fun `fetch leaves out a position the converter cannot use`() = runTest {
        val rig = TransportRig { json(HttpStatusCode.OK, """{"document":"$EPUB_DOC","progress":"garbage","percentage":0.2,"timestamp":1}""") }

        assertEquals(emptyMap(), rig.transport.fetchProgress(setOf(EPUB_DOC)))
    }

    @Test
    fun `fetch with a refused key fails loudly with the typed error and no key in the message`() = runTest {
        val rig = TransportRig { json(HttpStatusCode.Unauthorized, """{"code":2001,"message":"Unauthorized"}""") }

        val thrown = assertFailsWith<KosyncTransportException> { rig.transport.fetchProgress(setOf(EPUB_DOC)) }

        assertEquals(KosyncError.Unauthorized, thrown.error)
        assertFalse(thrown.message.orEmpty().contains(AUTH.key), thrown.message)
    }

    @Test
    fun `fetch with a 404 fails as a bad server and returns nothing to push over`() = runTest {
        val rig = TransportRig { respond("<html>404</html>", HttpStatusCode.NotFound, headersOf(HttpHeaders.ContentType, "text/html")) }

        val thrown = assertFailsWith<KosyncTransportException> { rig.transport.fetchProgress(setOf(EPUB_DOC)) }

        assertEquals(KosyncError.BadServer(404, KosyncBadServer.NotKosync), thrown.error)
    }

    @Test
    fun `fetch with the server down fails with the typed error`() = runTest {
        val rig = TransportRig { respond("error code: 522", HttpStatusCode(522, "x")) }

        val thrown = assertFailsWith<KosyncTransportException> { rig.transport.fetchProgress(setOf(EPUB_DOC)) }

        assertEquals(KosyncError.Unreachable(522), thrown.error)
    }

    // ---- push ------------------------------------------------------------------

    @Test
    fun `push sends an epub as the xpointer with this install's device and id`() = runTest {
        val rig = TransportRig(
            converter = FakeConverter(fromParrotAnswer = xpointerAnswer("/body/DocFragment[2]/body/div/p[1]/text().12", ParrotToXPointerRung.Progression)),
        ) { json(HttpStatusCode.OK, """{"document":"$EPUB_DOC","timestamp":1794482771}""") }

        val results = rig.transport.pushProgress(listOf(mutation(EPUB_DOC, epubSnapshot())))

        assertEquals(listOf(ProgressPushResult.Accepted("m-1", null)), results)
        val request = rig.requests.single()
        assertEquals("PUT http://nas.home:17200/syncs/progress", "${request.method.value} ${request.url}")
        assertEquals(AUTH.key, request.headers["x-auth-key"])
        val body = Json.parseToJsonElement(request.body.toByteArray().decodeToString()).jsonObject
        assertEquals(EPUB_DOC, body.getValue("document").jsonPrimitive.content)
        assertEquals("/body/DocFragment[2]/body/div/p[1]/text().12", body.getValue("progress").jsonPrimitive.content)
        assertEquals(0.4, body.getValue("percentage").jsonPrimitive.content.toDouble())
        assertEquals("Parrot Android", body.getValue("device").jsonPrimitive.content)
        assertEquals("parrot-install-1", body.getValue("device_id").jsonPrimitive.content)
    }

    @Test
    fun `push sends a pdf as a page string`() = runTest {
        val rig = TransportRig { json(HttpStatusCode.OK, """{"document":"$PDF_DOC","timestamp":5}""") }

        val results = rig.transport.pushProgress(listOf(mutation(PDF_DOC, pdfSnapshot(page = 3))))

        assertEquals(listOf(ProgressPushResult.Accepted("m-1", null)), results)
        val body = Json.parseToJsonElement(rig.requests.single().body.toByteArray().decodeToString()).jsonObject
        assertEquals("3", body.getValue("progress").jsonPrimitive.content)
        assertEquals(0.6, body.getValue("percentage").jsonPrimitive.content.toDouble())
    }

    @Test
    fun `push 401 keeps the place and says to sign in again`() = runTest {
        val rig = TransportRig(converter = FakeConverter(fromParrotAnswer = xpointerAnswer("/body/DocFragment[2]/body"))) {
            json(HttpStatusCode.Unauthorized, """{"code":2001,"message":"Unauthorized"}""")
        }

        val rejected = assertIs<ProgressPushResult.Rejected>(rig.transport.pushProgress(listOf(mutation(EPUB_DOC, epubSnapshot()))).single())

        assertFalse(rejected.permanent, "a refused login is the person's to fix; the place must stay queued")
        assertTrue(rejected.reason.contains("sign in", ignoreCase = true), rejected.reason)
        assertFalse(rejected.reason.contains(AUTH.key))
    }

    @Test
    fun `push 403 is a permanent rejection`() = runTest {
        val rig = TransportRig(converter = FakeConverter(fromParrotAnswer = xpointerAnswer("/body/DocFragment[2]/body"))) {
            json(HttpStatusCode.Forbidden, """{"code":2003,"message":"Invalid request"}""")
        }

        assertTrue(assertIs<ProgressPushResult.Rejected>(rig.transport.pushProgress(listOf(mutation(EPUB_DOC, epubSnapshot()))).single()).permanent)
    }

    @Test
    fun `push to a server that is down is retried later`() = runTest {
        val rig = TransportRig(converter = FakeConverter(fromParrotAnswer = xpointerAnswer("/body/DocFragment[2]/body"))) {
            respond("error code: 522", HttpStatusCode(522, "x"))
        }

        val rejected = assertIs<ProgressPushResult.Rejected>(rig.transport.pushProgress(listOf(mutation(EPUB_DOC, epubSnapshot()))).single())

        assertFalse(rejected.permanent)
        assertTrue(rejected.reason.contains("522"), rejected.reason)
    }

    @Test
    fun `push to a transport failure is retried later`() = runTest {
        val transport = KosyncProgressTransport(
            api = KosyncApi(HttpClient(MockEngine { throw RuntimeException("Unable to resolve host") }), "http://nas.home:17200"),
            auth = AUTH,
            books = { EPUB_BOOK },
            mapper = KosyncProgressMapper(FakeConverter(fromParrotAnswer = xpointerAnswer("/body/DocFragment[2]/body"))),
            serverId = "kosync-1",
            device = DEVICE,
        )

        val rejected = assertIs<ProgressPushResult.Rejected>(transport.pushProgress(listOf(mutation(EPUB_DOC, epubSnapshot()))).single())

        assertFalse(rejected.permanent)
    }

    @Test
    fun `after one place could not reach the server the rest of the batch is not tried`() = runTest {
        var calls = 0
        val transport = KosyncProgressTransport(
            api = KosyncApi(HttpClient(MockEngine { calls++; throw RuntimeException("Unable to resolve host") }), "http://nas.home:17200"),
            auth = AUTH,
            books = { EPUB_BOOK },
            mapper = KosyncProgressMapper(FakeConverter(fromParrotAnswer = xpointerAnswer("/body/DocFragment[2]/body"))),
            serverId = "kosync-1",
            device = DEVICE,
        )

        val results = transport.pushProgress(listOf(
            mutation(EPUB_DOC, epubSnapshot(), id = "m-1"), mutation(EPUB_DOC, epubSnapshot(), id = "m-2"), mutation(EPUB_DOC, epubSnapshot(), id = "m-3"),
        ))

        assertEquals(3, results.size)
        assertTrue(results.all { it is ProgressPushResult.Rejected && !it.permanent })
        assertEquals(1, calls, "each try against a hung server costs its whole timeout")
        assertTrue(transport.unreachable)
    }

    @Test
    fun `push to a server that is not a kosync server waits a long time before trying again`() = runTest {
        val rig = TransportRig(converter = FakeConverter(fromParrotAnswer = xpointerAnswer("/body/DocFragment[2]/body"))) {
            json(HttpStatusCode.PreconditionFailed, """{"code":101,"message":"Invalid Accept header format."}""")
        }

        val rejected = assertIs<ProgressPushResult.Rejected>(rig.transport.pushProgress(listOf(mutation(EPUB_DOC, epubSnapshot()))).single())

        assertFalse(rejected.permanent)
        assertEquals(KosyncProgressTransport.BAD_SERVER_RETRY_AFTER_MILLIS, rejected.retryAfterMillis)
    }

    @Test
    fun `push to a server that moved says where and is retried later`() = runTest {
        val rig = TransportRig(converter = FakeConverter(fromParrotAnswer = xpointerAnswer("/body/DocFragment[2]/body"))) {
            respond("", HttpStatusCode.TemporaryRedirect, headersOf(HttpHeaders.Location, "https://sync.example.org/syncs/progress"))
        }

        val rejected = assertIs<ProgressPushResult.Rejected>(rig.transport.pushProgress(listOf(mutation(EPUB_DOC, epubSnapshot()))).single())

        assertFalse(rejected.permanent)
        assertTrue(rejected.reason.contains("https://sync.example.org/syncs/progress"), rejected.reason)
        assertTrue(rejected.reason.contains("update the address"), rejected.reason)
        assertEquals(1, rig.requests.size)
    }

    @Test
    fun `push of an audiobook is a permanent rejection and nothing is sent`() = runTest {
        val rig = TransportRig { json(HttpStatusCode.OK, "{}") }

        val rejected = assertIs<ProgressPushResult.Rejected>(rig.transport.pushProgress(listOf(mutation(EPUB_DOC, epubSnapshot(), kind = ProgressKind.AUDIO))).single())

        assertTrue(rejected.permanent)
        assertEquals(0, rig.requests.size)
    }

    @Test
    fun `push of a place that is not in the book is a permanent rejection and nothing is sent`() = runTest {
        val rig = TransportRig(converter = FakeConverter(fromParrotAnswer = com.github.michaelbull.result.Ok(null))) { json(HttpStatusCode.OK, "{}") }

        val rejected = assertIs<ProgressPushResult.Rejected>(rig.transport.pushProgress(listOf(mutation(EPUB_DOC, epubSnapshot()))).single())

        assertTrue(rejected.permanent)
        assertEquals(0, rig.requests.size)
    }

    @Test
    fun `push of a book whose file is not on this device is retried later and nothing is sent`() = runTest {
        val rig = TransportRig(books = mapOf(EPUB_DOC to EPUB_BOOK.copy(filePath = null))) { json(HttpStatusCode.OK, "{}") }

        val rejected = assertIs<ProgressPushResult.Rejected>(rig.transport.pushProgress(listOf(mutation(EPUB_DOC, epubSnapshot()))).single())

        assertFalse(rejected.permanent)
        assertTrue(rejected.retryAfterMillis != null)
        assertEquals(0, rig.requests.size)
    }

    @Test
    fun `push of a document that is not a book here is a permanent rejection`() = runTest {
        val rig = TransportRig(books = emptyMap()) { json(HttpStatusCode.OK, "{}") }

        val rejected = assertIs<ProgressPushResult.Rejected>(rig.transport.pushProgress(listOf(mutation(EPUB_DOC, epubSnapshot()))).single())

        assertTrue(rejected.permanent)
        assertEquals(0, rig.requests.size)
    }

    @Test
    fun `each mutation gets its own result in order and an accepted push carries no version`() = runTest {
        var puts = 0
        val rig = TransportRig(converter = FakeConverter(fromParrotAnswer = xpointerAnswer("/body/DocFragment[2]/body"))) {
            puts++
            json(HttpStatusCode.OK, """{"document":"x","timestamp":$puts}""")
        }

        val results = rig.transport.pushProgress(listOf(mutation(EPUB_DOC, epubSnapshot(), id = "a"), mutation(PDF_DOC, pdfSnapshot(2), id = "b")))

        assertEquals(listOf("a", "b"), results.map { it.mutationId })
        // The server timestamp is not a Parrot Cloud revision: the engine would write a version into the place's remoteRevision.
        assertEquals(listOf(null, null), results.map { (it as ProgressPushResult.Accepted).version })
    }
}

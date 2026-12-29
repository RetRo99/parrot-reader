package com.retro99.server.webdav

import com.github.michaelbull.result.get
import com.github.michaelbull.result.getError
import com.retro99.base.result.AppError
import com.retro99.opds.implementation.transport.KtorOpdsTransport
import com.retro99.preferences.testing.InMemoryPreferences
import com.retro99.server.api.*
import com.retro99.server.implementation.CatalogueAccessStoreImpl
import com.retro99.server.implementation.OpdsCredentialStoreImpl
import io.ktor.client.engine.mock.*
import io.ktor.client.request.HttpRequestData
import io.ktor.http.*
import io.ktor.utils.io.ByteReadChannel
import com.retro99.opds.api.model.OpdsBudgets
import kotlinx.coroutines.test.runTest
import kotlin.test.*

class WebdavCatalogueRepositoryTest {
    private val account = OpdsAccountDetails("rok", "app-password")
    private val basic = "Basic cm9rOmFwcC1wYXNzd29yZA=="
    private val seen = mutableListOf<HttpRequestData>()
    private val davRoot = "https://cloud.example/remote.php/dav/files/rok/"

    private fun listing(vararg hrefs: String) = """<?xml version="1.0"?><d:multistatus xmlns:d="DAV:">""" +
        hrefs.joinToString("") { href ->
            val folder = href.endsWith("/")
            "<d:response><d:href>$href</d:href><d:propstat><d:prop>" +
                (if (folder) "<d:resourcetype><d:collection/></d:resourcetype>" else "<d:resourcetype/><d:getcontentlength>4</d:getcontentlength>") +
                "</d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response>"
        } + "</d:multistatus>"

    private val root = listing("/remote.php/dav/files/rok/", "/remote.php/dav/files/rok/Books/", "/remote.php/dav/files/rok/a.epub")

    private class Fixture(val repository: WebdavCatalogueRepository, val access: CatalogueAccessStoreImpl)

    private fun fixture(
        baseUrl: String = davRoot,
        withAccount: Boolean = true,
        handler: MockRequestHandler,
    ): Fixture {
        val preferences = InMemoryPreferences()
        val credentials = OpdsCredentialStoreImpl(preferences)
        val access = CatalogueAccessStoreImpl(preferences)
        val config = ServerConfig("src", "My cloud", ServerType.Webdav, baseUrl, 0)
        val engine = MockEngine { request -> seen += request; handler(request) }
        return Fixture(
            WebdavCatalogueRepository(
                "p", config, KtorOpdsTransport(engine, baseUrl), credentials, access, { true }, { 10L },
                accountOverride = if (withAccount) ({ account }) else null,
                recordAccessUpdates = false,
            ),
            access,
        )
    }

    private fun MockRequestHandleScope.multistatus(body: String) =
        respond(body, HttpStatusCode.MultiStatus, headersOf(HttpHeaders.ContentType, "application/xml; charset=utf-8"))

    @Test fun `a folder is asked for with PROPFIND depth 1 and the account`() = runTest {
        val f = fixture { multistatus(root) }
        val page = assertIs<CatalogueFeedDocument>(f.repository.getRoot().get())

        val request = seen.single()
        assertEquals("PROPFIND", request.method.value)
        assertEquals("1", request.headers["Depth"])
        assertEquals(basic, request.headers[HttpHeaders.Authorization])
        assertEquals(davRoot, request.url.toString())
        assertEquals("My cloud", page.metadata.title.translations.getValue("und"))
        assertEquals(listOf("Books"), page.navigation.map { it.title.translations.getValue("und") })
        assertEquals(listOf("a"), page.publications.map { it.title.translations.getValue("und") })
    }

    @Test fun `a folder link opens that folder with the same account`() = runTest {
        val f = fixture { request ->
            if (request.url.encodedPath.endsWith("/Books/")) multistatus(listing("/remote.php/dav/files/rok/Books/", "/remote.php/dav/files/rok/Books/b.pdf"))
            else multistatus(root)
        }
        val page = assertIs<CatalogueFeedDocument>(f.repository.getRoot().get())
        val sub = assertIs<CatalogueFeedDocument>(f.repository.getDocument(page.navigation.single().links.single().target!!).get())

        assertEquals("https://cloud.example/remote.php/dav/files/rok/Books/", seen.last().url.toString())
        assertEquals(basic, seen.last().headers[HttpHeaders.Authorization])
        assertEquals(listOf("b"), sub.publications.map { it.title.translations.getValue("und") })
        assertEquals("Books", sub.metadata.title.translations.getValue("und"))
    }

    @Test fun `the account is never sent to another host`() = runTest {
        val f = fixture { multistatus(listing("/remote.php/dav/files/rok/", "https://evil.example/remote.php/dav/files/rok/Books/")) }
        val page = assertIs<CatalogueFeedDocument>(f.repository.getRoot().get())
        assertTrue(page.navigation.isEmpty(), "an entry on another host must not become a folder")
        assertTrue(seen.all { it.url.host == "cloud.example" })
    }

    @Test fun `a redirect to another host does not carry the account`() = runTest {
        val f = fixture { request ->
            if (request.url.host == "cloud.example") respond("", HttpStatusCode.TemporaryRedirect, headersOf(HttpHeaders.Location, "https://other.example/dav/"))
            else multistatus(root)
        }
        f.repository.getRoot()
        val hop = seen.single { it.url.host == "other.example" }
        assertNull(hop.headers[HttpHeaders.Authorization])
        assertEquals("PROPFIND", hop.method.value)
    }

    @Test fun `401 is sign in needed and a wrong password with an account is told apart by the validator`() = runTest {
        val f = fixture(withAccount = false) { respond("", HttpStatusCode.Unauthorized, headersOf(HttpHeaders.WWWAuthenticate, "Basic realm=\"cloud\"")) }
        val error = assertIs<AppError.ApiError>(f.repository.getRoot().getError())
        assertEquals(CatalogueErrorKind.SignInNeeded.name, error.message)
    }

    @Test fun `405 and 501 mean this is not a WebDAV server`() = runTest {
        for (status in listOf(HttpStatusCode.MethodNotAllowed, HttpStatusCode.NotImplemented)) {
            val f = fixture { respond("", status) }
            val error = assertIs<AppError.ApiError>(f.repository.getRoot().getError())
            assertEquals("NotCatalogue", error.message, "status $status")
        }
    }

    @Test fun `a web page with status 200 is a web page not a server`() = runTest {
        val f = fixture { respond("<html></html>", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "text/html")) }
        assertEquals("WebPage", assertIs<AppError.ApiError>(f.repository.getRoot().getError()).message)
    }

    @Test fun `a 207 that is not a multistatus is not a server`() = runTest {
        val f = fixture { multistatus("<html><body/></html>") }
        assertEquals("NotCatalogue", assertIs<AppError.ApiError>(f.repository.getRoot().getError()).message)
    }

    @Test fun `a listing with a DOCTYPE is refused`() = runTest {
        val f = fixture { multistatus("""<?xml version="1.0"?><!DOCTYPE x [<!ENTITY a "b">]><d:multistatus xmlns:d="DAV:"/>""") }
        assertEquals(CatalogueErrorKind.InvalidDocument.name, assertIs<AppError.ApiError>(f.repository.getRoot().getError()).message)
    }

    @Test fun `a missing folder is not found`() = runTest {
        val f = fixture { respond("", HttpStatusCode.NotFound) }
        assertEquals(CatalogueErrorKind.NotFound.name, assertIs<AppError.ApiError>(f.repository.getRoot().getError()).message)
    }

    @Test fun `a download fetches the file by its own address with the account and streams it`() = runTest {
        val f = fixture { request ->
            if (request.method.value == "PROPFIND") multistatus(root)
            else respond(ByteReadChannel(byteArrayOf(1, 2, 3, 4)), HttpStatusCode.OK, headersOf(HttpHeaders.ContentLength, "4"))
        }
        val page = assertIs<CatalogueFeedDocument>(f.repository.getRoot().get())
        val book = page.publications.single()
        val locator = assertNotNull(f.repository.locate(page, book, book.acquisitionChoices.single()))
        val sink = object : CatalogueFileSink {
            var bytes = ByteArray(0)
            override suspend fun write(buffer: ByteArray, length: Int) { bytes += buffer.copyOf(length) }
        }

        val outcome = assertIs<CatalogueDownloadOutcome.Complete>(f.repository.download(locator, sink))

        assertEquals(4L, outcome.bytes)
        assertContentEquals(byteArrayOf(1, 2, 3, 4), sink.bytes)
        val get = seen.last()
        assertEquals("GET", get.method.value)
        assertEquals("https://cloud.example/remote.php/dav/files/rok/a.epub", get.url.toString())
        assertEquals(basic, get.headers[HttpHeaders.Authorization])
    }

    @Test fun `a locator for a file on another host is refused before anything is sent`() = runTest {
        val f = fixture { multistatus(root) }
        val foreign = CatalogueAcquisitionLocator(davRoot, "https://evil.example/a.epub", "application/epub+zip#1")
        val sink = object : CatalogueFileSink { override suspend fun write(buffer: ByteArray, length: Int) = Unit }

        val outcome = assertIs<CatalogueDownloadOutcome.Failed>(f.repository.download(foreign, sink))

        assertEquals(CatalogueDownloadFailure.Refused, outcome.kind)
        assertTrue(seen.isEmpty())
    }

    @Test fun `a file that is gone is refused and a server error is a connection failure`() = runTest {
        for ((status, expected) in listOf(HttpStatusCode.NotFound to CatalogueDownloadFailure.Refused, HttpStatusCode.InternalServerError to CatalogueDownloadFailure.Connection, HttpStatusCode.Unauthorized to CatalogueDownloadFailure.Refused)) {
            val f = fixture { request -> if (request.method.value == "PROPFIND") multistatus(root) else respond("", status) }
            val page = assertIs<CatalogueFeedDocument>(f.repository.getRoot().get())
            val book = page.publications.single()
            val locator = assertNotNull(f.repository.locate(page, book, book.acquisitionChoices.single()))
            val outcome = assertIs<CatalogueDownloadOutcome.Failed>(f.repository.download(locator, object : CatalogueFileSink { override suspend fun write(buffer: ByteArray, length: Int) = Unit }))
            // Basic is not offered by the mock's 401, so it reads as an unsupported sign-in: refused.
            assertEquals(expected, outcome.kind, "status $status")
        }
    }

    @Test fun `a password goes over plain http to a local network host`() = runTest {
        val f = fixture(baseUrl = "http://192.168.1.20:8080/dav/") { multistatus(listing("/dav/", "/dav/a.epub")) }
        assertTrue(f.repository.getRoot().isOk)
        assertEquals(basic, seen.single().headers[HttpHeaders.Authorization])
    }

    @Test fun `a password is never sent over plain http to a public host`() = runTest {
        val f = fixture(baseUrl = "http://cloud.example/dav/") { multistatus(listing("/dav/")) }
        val error = f.repository.getRoot().getError()
        assertNotNull(error)
        assertTrue(seen.isEmpty(), "nothing may leave the device")
    }

    @Test fun `search is not offered`() = runTest {
        val f = fixture { multistatus(root) }
        val page = f.repository.getRoot().get()!!
        assertNull(f.repository.discoverSearch(page).get())
    }

    @Test fun `a public server cannot send the phone to a home network address`() = runTest {
        val f = fixture { request ->
            if (request.url.host == "cloud.example") respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, "https://192.168.1.1/dav/")) else multistatus(root)
        }
        val error = assertIs<AppError.ApiError>(f.repository.getRoot().getError())
        assertEquals(CatalogueErrorKind.SecurityPolicy.name, error.message)
        assertTrue(seen.none { it.url.host == "192.168.1.1" }, "the home address must not be contacted")
    }

    @Test fun `a download that is redirected to a home network address is refused before it is contacted`() = runTest {
        val f = fixture { request ->
            when {
                request.method.value == "PROPFIND" -> multistatus(root)
                request.url.host == "cloud.example" -> respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, "https://192.168.1.1/a.epub"))
                else -> respond(ByteReadChannel(byteArrayOf(1)), HttpStatusCode.OK, headersOf(HttpHeaders.ContentLength, "1"))
            }
        }
        val page = assertIs<CatalogueFeedDocument>(f.repository.getRoot().get())
        val book = page.publications.single()
        val locator = assertNotNull(f.repository.locate(page, book, book.acquisitionChoices.single()))
        assertIs<CatalogueDownloadOutcome.Failed>(f.repository.download(locator, object : CatalogueFileSink { override suspend fun write(buffer: ByteArray, length: Int) = Unit }))
        assertTrue(seen.none { it.url.host == "192.168.1.1" })
    }

    @Test fun `a listing answered by another host after a redirect is not shown as the server's`() = runTest {
        val f = fixture { request ->
            if (request.url.host == "cloud.example") respond("", HttpStatusCode.TemporaryRedirect, headersOf(HttpHeaders.Location, "https://other.example/dav/"))
            else multistatus(listing("/dav/", "/dav/Secret/", "/dav/b.epub"))
        }
        val error = assertIs<AppError.ApiError>(f.repository.getRoot().getError())
        assertEquals(CatalogueErrorKind.SecurityPolicy.name, error.message)
    }

    @Test fun `an origin that cannot be read is never the same as another one`() {
        assertFalse(sameOrigin("https://a@x.example/", "https://a@x.example/"))
        assertFalse(sameOrigin("ftp://x.example/", "ftp://x.example/"))
        assertFalse(sameOrigin("", ""))
        assertFalse(sameOrigin("https://x.example/", "https://y.example/"))
        assertTrue(sameOrigin("https://X.example/a", "https://x.example:443/b"))
    }

    @Test fun `a big folder of mostly other files still lists its books`() = runTest {
        val others = Array(2500) { "/remote.php/dav/files/rok/n$it.jpg" }
        val f = fixture { multistatus(listing("/remote.php/dav/files/rok/", "/remote.php/dav/files/rok/Books/", "/remote.php/dav/files/rok/a.epub", *others)) }
        val page = assertIs<CatalogueFeedDocument>(f.repository.getRoot().get())
        assertEquals(listOf("a"), page.publications.map { it.title.translations.getValue("und") })
        assertEquals(listOf("Books"), page.navigation.map { it.title.translations.getValue("und") })
    }

    @Test fun `a folder of 2100 books is listed (QA-BUG-0638)`() = runTest {
        val books = Array(2100) { "/remote.php/dav/files/rok/b$it.epub" }
        val f = fixture { multistatus(listing("/remote.php/dav/files/rok/", *books)) }
        assertEquals(2100, assertIs<CatalogueFeedDocument>(f.repository.getRoot().get()).publications.size)
    }

    /** One entry as a Nextcloud answers the properties Parrot asks for, about 1 KB with the long href and the 404 block. */
    private fun realisticEntry(i: Int): String {
        val name = "A long book title for the shelf number $i - The Subtitle That Publishers Add To Everything - Some Author Name (Publisher, 2019).epub"
        return "<d:response><d:href>/remote.php/dav/files/rok/Books/Fiction/$name</d:href><d:propstat><d:prop>" +
            "<d:displayname>$name</d:displayname><d:resourcetype/><d:getcontentlength>1234567</d:getcontentlength>" +
            "<d:getcontenttype>application/epub+zip</d:getcontenttype><d:getlastmodified>Mon, 03 Nov 2026 10:00:00 GMT</d:getlastmodified>" +
            "</d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response>"
    }

    private fun realisticListing(count: Int) = """<?xml version="1.0"?><d:multistatus xmlns:d="DAV:">""" +
        "<d:response><d:href>/remote.php/dav/files/rok/Books/Fiction/</d:href><d:propstat><d:prop><d:resourcetype><d:collection/></d:resourcetype></d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response>" +
        (0 until count).joinToString("") { realisticEntry(it) } + "</d:multistatus>"

    @Test fun `a folder of 9999 books with real size entries is listed (QA-BUG-0638)`() = runTest {
        val body = realisticListing(9_999)
        assertTrue(body.length > OpdsBudgets.MAX_RESPONSE_BYTES, "the answer is over the feed cap: ${body.length}")
        val f = fixture { multistatus(body) }
        assertEquals(9_999, assertIs<CatalogueFeedDocument>(f.repository.getRoot().get()).publications.size)
    }

    @Test fun `a folder of more books than the page limit is too large`() = runTest {
        val books = Array(10_100) { "/remote.php/dav/files/rok/b$it.epub" }
        val f = fixture { multistatus(listing("/remote.php/dav/files/rok/", *books)) }
        assertEquals(CatalogueErrorKind.TooLarge.name, assertIs<AppError.ApiError>(f.repository.getRoot().getError()).message)
    }

    // QA-BUG-0633: the tracks of a folder audiobook.
    private val saga = "${davRoot}Saga/"
    private val folderLocator = CatalogueAcquisitionLocator(saga, saga, "audio/mpeg#1")
    private val sagaListing = listing(
        "/remote.php/dav/files/rok/Saga/", "/remote.php/dav/files/rok/Saga/10.mp3", "/remote.php/dav/files/rok/Saga/2.mp3",
        "/remote.php/dav/files/rok/Saga/1.mp3", "/remote.php/dav/files/rok/Saga/notes.txt", "/remote.php/dav/files/rok/Saga/cover.jpg",
        "/remote.php/dav/files/rok/Saga/Extras/",
    )

    @Test fun `the tracks of a folder come back in natural name order with their own locators and the account`() = runTest {
        val f = fixture { multistatus(sagaListing) }

        val outcome = assertIs<CatalogueTracksOutcome.Tracks>(f.repository.tracksOf(folderLocator))

        assertEquals(listOf("1.mp3", "2.mp3", "10.mp3"), outcome.tracks.map { it.locator.publicationKey.substringAfterLast('/') })
        outcome.tracks.forEach { track ->
            assertEquals(saga, track.locator.documentUrl)
            assertEquals("audio/mpeg#1", track.locator.representationKey)
            assertEquals(4L, track.sizeBytes)
        }
        val request = seen.single()
        assertEquals("PROPFIND", request.method.value)
        assertEquals(saga, request.url.toString())
        assertEquals(basic, request.headers[HttpHeaders.Authorization])
    }

    @Test fun `a locator of one file is a single file and nothing is sent`() = runTest {
        val f = fixture { multistatus(sagaListing) }

        val outcome = f.repository.tracksOf(CatalogueAcquisitionLocator(saga, "${saga}1.mp3", "audio/mpeg#1"))

        assertEquals(CatalogueTracksOutcome.SingleFile, outcome)
        assertTrue(seen.isEmpty())
    }

    @Test fun `a folder that holds no audio any more is refused and an unreachable one is a connection failure`() = runTest {
        val empty = fixture { multistatus(listing("/remote.php/dav/files/rok/Saga/", "/remote.php/dav/files/rok/Saga/notes.txt")) }
        assertEquals(CatalogueTracksOutcome.Failed(CatalogueDownloadFailure.Refused), empty.repository.tracksOf(folderLocator))
        val gone = fixture { respond("", HttpStatusCode.NotFound) }
        assertEquals(CatalogueTracksOutcome.Failed(CatalogueDownloadFailure.Refused), gone.repository.tracksOf(folderLocator))
        val broken = fixture { respond("", HttpStatusCode.InternalServerError) }
        assertEquals(CatalogueTracksOutcome.Failed(CatalogueDownloadFailure.Connection), broken.repository.tracksOf(folderLocator))
    }

    @Test fun `a folder on another host is refused before anything is sent`() = runTest {
        val f = fixture { multistatus(sagaListing) }
        val foreign = CatalogueAcquisitionLocator(saga, "https://evil.example/Saga/", "audio/mpeg#1")

        assertEquals(CatalogueTracksOutcome.Failed(CatalogueDownloadFailure.Refused), f.repository.tracksOf(foreign))
        assertTrue(seen.isEmpty())
    }

    @Test fun `the audiobook of a folder page has a locator that names the folder`() = runTest {
        val f = fixture { request ->
            if (request.url.encodedPath.endsWith("/Saga/")) multistatus(sagaListing)
            else multistatus(listing("/remote.php/dav/files/rok/", "/remote.php/dav/files/rok/Saga/"))
        }
        val root = assertIs<CatalogueFeedDocument>(f.repository.getRoot().get())
        val page = assertIs<CatalogueFeedDocument>(f.repository.getDocument(root.navigation.single().links.single().target!!).get())
        val book = page.publications.single { it.identity.value == saga }

        val locator = assertNotNull(f.repository.locate(page, book, book.acquisitionChoices.single()))

        assertEquals(saga, locator.publicationKey)
        assertEquals("audio/mpeg#1", locator.representationKey)
    }
    @Test fun `every track request carries the account and a track on another host is neither listed nor fetched`() = runTest {
        val f = fixture { request ->
            if (request.method.value == "PROPFIND") multistatus(sagaListing.replace("</d:multistatus>", listing("https://evil.example/Saga/9.mp3").substringAfter("<d:multistatus xmlns:d=\"DAV:\">")))
            else respond(ByteReadChannel(byteArrayOf(1, 2, 3, 4)), HttpStatusCode.OK, headersOf(HttpHeaders.ContentLength, "4"))
        }
        val tracks = assertIs<CatalogueTracksOutcome.Tracks>(f.repository.tracksOf(folderLocator)).tracks
        assertEquals(3, tracks.size, "the track on another host is not listed")
        val sink = object : CatalogueFileSink { override suspend fun write(buffer: ByteArray, length: Int) = Unit }

        tracks.forEach { track -> assertIs<CatalogueDownloadOutcome.Complete>(f.repository.download(track.locator, sink)) }
        val foreign = CatalogueAcquisitionLocator(saga, "https://evil.example/Saga/9.mp3", "audio/mpeg#1")
        assertEquals(CatalogueDownloadFailure.Refused, assertIs<CatalogueDownloadOutcome.Failed>(f.repository.download(foreign, sink)).kind)

        val gets = seen.filter { it.method.value == "GET" }
        assertEquals(3, gets.size, "nothing was sent to the other host")
        gets.forEach { get ->
            assertEquals(basic, get.headers[HttpHeaders.Authorization], get.url.toString())
            assertTrue(get.url.toString().startsWith("https://cloud.example/remote.php/dav/files/rok/Saga/"), get.url.toString())
        }
    }
}

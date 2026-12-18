package com.retro99.books.data

import com.retro99.books.domain.ReadAnything
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import java.net.InetSocketAddress
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** The fetch of a shared link against a local server: a page, a PDF, a redirect, a refusal. */
class ArticleLinkFetcherTest {
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    private val base get() = "http://127.0.0.1:${server.address.port}"
    private val pdf = "%PDF-1.4\n1 0 obj\n<<>>\nendobj\ntrailer\n<<>>\n%%EOF\n".encodeToByteArray()
    private val page = "<html lang=\"en\"><head><title>Made-up tides | Site</title></head><body><nav><a href=\"/\">Home</a></nav><article>" +
        "<p>${"The tide came in over the flat sand, slowly and then all at once, and the gulls moved up the beach. ".repeat(5)}</p></article>" +
        "<footer>Footer text</footer></body></html>"

    init {
        fun serve(path: String, type: String?, status: Int = 200, body: ByteArray, headers: Map<String, String> = emptyMap()) {
            server.createContext(path) { ex ->
                type?.let { ex.responseHeaders.add("Content-Type", it) }
                headers.forEach { (k, v) -> ex.responseHeaders.add(k, v) }
                ex.sendResponseHeaders(status, if (body.isEmpty()) -1 else body.size.toLong())
                if (body.isNotEmpty()) ex.responseBody.use { it.write(body) }
                ex.close()
            }
        }
        serve("/article", "text/html; charset=utf-8", body = page.encodeToByteArray())
        serve("/paper.pdf", "application/pdf", body = pdf)
        serve("/moved", null, 302, ByteArray(0), mapOf("Location" to "/article"))
        serve("/missing", "text/html", 404, "gone".encodeToByteArray())
        serve("/picture", "image/png", body = byteArrayOf(1, 2, 3))
        serve("/spacey", null, 302, ByteArray(0), mapOf("Location" to "/sp acey|x"))
        serve("/sp", "text/html; charset=utf-8", body = page.encodeToByteArray())
        serve("/ftp", null, 302, ByteArray(0), mapOf("Location" to "ftp://127.0.0.1/file"))
        serve("/loop", null, 302, ByteArray(0), mapOf("Location" to "/loop"))
        serve("/huge", "text/html", body = ByteArray((ReadAnything.MAX_PAGE_BYTES) + 1024) { 'a'.code.toByte() })
        serve("/headers", "text/html; charset=utf-8", body = page.encodeToByteArray()) // records what was sent
        serve("/empty", "text/html", body = "<html><body><div id=root></div></body></html>".encodeToByteArray())
        server.start()
    }

    private val sent = java.util.concurrent.CopyOnWriteArrayList<Map<String, List<String>>>()

    @AfterTest
    fun stop() = server.stop(0)

    private fun fetch(path: String) = runBlocking { ArticleLinkFetcher().fetch(base + path) }

    @Test
    fun `a web page comes back as its article in an HTML file named by its title`() {
        val doc = assertIs<LinkFetch.Fetched>(fetch("/article")).document
        assertEquals("Made-up tides.html", doc.fileName)
        val html = doc.bytes.decodeToString()
        assertContains(html, "The tide came in")
        assertTrue("Footer text" !in html && "Home" !in html)
        assertContains(html, "Source: <a href=\"$base/article\">")
    }

    @Test
    fun `a link to a PDF comes back as the PDF itself`() {
        val doc = assertIs<LinkFetch.Fetched>(fetch("/paper.pdf")).document
        assertEquals("paper.pdf", doc.fileName)
        assertEquals(pdf.toList(), doc.bytes.toList())
    }

    @Test
    fun `a redirect is followed`() {
        assertEquals("Made-up tides.html", assertIs<LinkFetch.Fetched>(fetch("/moved")).document.fileName)
    }

    @Test
    fun `a missing page a picture and an app shell are refused with their reason`() {
        assertEquals(404, assertIs<LinkFetch.Failed>(fetch("/missing")).status)
        assertIs<LinkFetch.UnsupportedType>(fetch("/picture"))
        assertIs<LinkFetch.NoText>(fetch("/empty"))
    }

    @Test
    fun `a server that is not there is a failure and not a crash`() {
        val dead = runBlocking { ArticleLinkFetcher().fetch("http://127.0.0.1:1/x") }
        assertIs<LinkFetch.Failed>(dead)
        assertIs<LinkFetch.Failed>(runBlocking { ArticleLinkFetcher().fetch("ftp://example.org/x") })
        assertEquals(5 shl 20, ReadAnything.MAX_PAGE_BYTES)
    }

    @Test
    fun `a redirect to an address with a space or a bar is followed`() {
        assertEquals("Made-up tides.html", assertIs<LinkFetch.Fetched>(fetch("/spacey")).document.fileName)
    }

    @Test
    fun `a redirect to another scheme and a redirect loop fail`() {
        assertIs<LinkFetch.Failed>(fetch("/ftp"))
        assertIs<LinkFetch.Failed>(fetch("/loop"))
    }

    @Test
    fun `a page over the limit is too large`() {
        assertIs<LinkFetch.TooLarge>(fetch("/huge"))
    }

    @Test
    fun `no cookie and no authorization header is sent even for an address with a user name`() {
        server.createContext("/seen") { ex ->
            sent += ex.requestHeaders.mapKeys { it.key.lowercase() }
            ex.responseHeaders.add("Content-Type", "text/html; charset=utf-8")
            val body = page.encodeToByteArray()
            ex.sendResponseHeaders(200, body.size.toLong()); ex.responseBody.use { it.write(body) }; ex.close()
        }
        runBlocking { ArticleLinkFetcher().fetch("http://user:secret@127.0.0.1:${server.address.port}/seen") }
        val headers = sent.single().keys
        assertTrue("cookie" !in headers && "authorization" !in headers && "referer" !in headers, headers.toString())
    }

    @Test
    fun `a failure never carries raw exception text for the user`() {
        val failed = runBlocking { ArticleLinkFetcher().fetch("http://127.0.0.1:1/x") }
        assertIs<LinkFetch.Failed>(failed)
        assertEquals(0, failed.status)
    }

    @Test
    fun `an https page may not redirect to http and no other scheme is allowed`() {
        assertTrue(ArticleLinkFetcher.redirectAllowed(java.net.URL("https://a.example/x"), java.net.URL("https://b.example/y")))
        assertTrue(ArticleLinkFetcher.redirectAllowed(java.net.URL("http://a.example/x"), java.net.URL("https://b.example/y")))
        assertTrue(!ArticleLinkFetcher.redirectAllowed(java.net.URL("https://a.example/x"), java.net.URL("http://b.example/y")))
    }
}

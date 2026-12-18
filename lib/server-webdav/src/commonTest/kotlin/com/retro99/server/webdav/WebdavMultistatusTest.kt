package com.retro99.server.webdav

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WebdavMultistatusTest {
    private fun parsed(xml: String) = assertIs<WebdavParse.Parsed>(parseMultistatus(xml)).entries

    private val nextcloud = """<?xml version="1.0"?>
<d:multistatus xmlns:d="DAV:" xmlns:s="http://sabredav.org/ns" xmlns:oc="http://owncloud.org/ns">
 <d:response><d:href>/remote.php/dav/files/rok/Books/</d:href>
  <d:propstat><d:prop><d:resourcetype><d:collection/></d:resourcetype><d:displayname>Books</d:displayname></d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat>
  <d:propstat><d:prop><d:getcontentlength/></d:prop><d:status>HTTP/1.1 404 Not Found</d:status></d:propstat></d:response>
 <d:response><d:href>/remote.php/dav/files/rok/Books/Moby%20Dick.epub</d:href>
  <d:propstat><d:prop><d:resourcetype/><d:getcontentlength>1234</d:getcontentlength><d:getcontenttype>application/epub+zip</d:getcontenttype><d:getlastmodified>Tue, 10 Nov 2026 10:00:00 GMT</d:getlastmodified></d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response>
 <d:response><d:href>/remote.php/dav/files/rok/Books/Fiction/</d:href>
  <d:propstat><d:prop><d:resourcetype><d:collection/></d:resourcetype></d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response>
</d:multistatus>"""

    @Test fun `a Nextcloud listing gives folders and files with their size and type`() {
        val entries = parsed(nextcloud)
        assertEquals(3, entries.size)
        assertEquals(WebdavEntry("/remote.php/dav/files/rok/Books/", true, "Books", null, null, null), entries[0])
        val file = entries[1]
        assertEquals("/remote.php/dav/files/rok/Books/Moby%20Dick.epub", file.href)
        assertEquals(false, file.isCollection)
        assertEquals(1234L, file.size)
        assertEquals("application/epub+zip", file.contentType)
        assertTrue(entries[2].isCollection)
    }

    @Test fun `any prefix and the default namespace read the same`() {
        val entries = parsed("""<multistatus xmlns="DAV:"><response><href>/a/</href><propstat><prop><resourcetype><collection/></resourcetype></prop><status>HTTP/1.1 200 OK</status></propstat></response></multistatus>""")
        assertEquals(1, entries.size)
        assertTrue(entries.single().isCollection)
        val upper = parsed("""<D:multistatus xmlns:D="DAV:"><D:response><D:href>/b.pdf</D:href><D:propstat><D:prop><D:getcontentlength>5</D:getcontentlength></D:prop><D:status>HTTP/1.1 200 OK</D:status></D:propstat></D:response></D:multistatus>""")
        assertEquals(5L, upper.single().size)
    }

    @Test fun `properties of a propstat that is not 2xx are ignored`() {
        val entries = parsed("""<d:multistatus xmlns:d="DAV:"><d:response><d:href>/x.epub</d:href><d:propstat><d:prop><d:getcontentlength>99</d:getcontentlength></d:prop><d:status>HTTP/1.1 404 Not Found</d:status></d:propstat></d:response></d:multistatus>""")
        assertNull(entries.single().size)
    }

    @Test fun `a response whose own status is an error is left out`() {
        val entries = parsed("""<d:multistatus xmlns:d="DAV:"><d:response><d:href>/gone.epub</d:href><d:status>HTTP/1.1 404 Not Found</d:status></d:response></d:multistatus>""")
        assertTrue(entries.isEmpty())
    }

    @Test fun `a DOCTYPE is refused before any entity is read`() {
        val xml = """<?xml version="1.0"?><!DOCTYPE d [<!ENTITY a "aaaaaaaaaa"><!ENTITY b "&a;&a;&a;&a;&a;&a;&a;&a;">]><d:multistatus xmlns:d="DAV:"><d:response><d:href>&b;</d:href></d:response></d:multistatus>"""
        assertEquals(WebdavParse.DoctypeRejected, parseMultistatus(xml))
    }

    @Test fun `an external entity is refused`() {
        val xml = """<?xml version="1.0"?><!DOCTYPE d [<!ENTITY x SYSTEM "file:///etc/passwd">]><d:multistatus xmlns:d="DAV:"><d:response><d:href>&x;</d:href></d:response></d:multistatus>"""
        val result = parseMultistatus(xml)
        assertTrue(result == WebdavParse.DoctypeRejected || result == WebdavParse.Malformed, "was $result")
    }

    @Test fun `an HTML page is not a multistatus`() {
        assertEquals(WebdavParse.NotMultistatus, parseMultistatus("<html><body>Login</body></html>"))
    }

    @Test fun `text that is not XML or is cut off is malformed`() {
        assertEquals(WebdavParse.Malformed, parseMultistatus("not xml at all"))
        assertEquals(WebdavParse.Malformed, parseMultistatus("<d:multistatus xmlns:d=\"DAV:\"><d:response><d:href>/a"))
    }

    @Test fun `a folder of 2500 books is listed`() {
        val responses = (1..2_500).joinToString("") { "<d:response><d:href>/f$it.epub</d:href></d:response>" }
        val parsed = parseMultistatus("<d:multistatus xmlns:d=\"DAV:\">$responses</d:multistatus>")
        assertEquals(2_500, (parsed as WebdavParse.Parsed).entries.size)
    }

    @Test fun `a folder of more entries than the ceiling is refused`() {
        val responses = (1..10_001).joinToString("") { "<d:response><d:href>/f$it.epub</d:href></d:response>" }
        assertEquals(WebdavParse.TooManyEntries, parseMultistatus("<d:multistatus xmlns:d=\"DAV:\">$responses</d:multistatus>"))
    }

    @Test fun `deep nesting is malformed not a stack overflow`() {
        val deep = "<d:multistatus xmlns:d=\"DAV:\">" + "<d:x>".repeat(500) + "</d:x>".repeat(500) + "</d:multistatus>"
        assertEquals(WebdavParse.Malformed, parseMultistatus(deep))
    }

    @Test fun `entities the XML standard predefines are read as text`() {
        val entries = parsed("""<d:multistatus xmlns:d="DAV:"><d:response><d:href>/R&amp;D/</d:href><d:propstat><d:prop><d:displayname>R&amp;D</d:displayname></d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response></d:multistatus>""")
        assertEquals("/R&D/", entries.single().href)
        assertEquals("R&D", entries.single().displayName)
    }
}

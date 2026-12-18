package com.retro99.base.server

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ServerAddressTest {

    @Test
    fun normalizeAddsHttpsWhenNoSchemeWasTyped() {
        assertEquals("https://books.example.com", ServerAddress.normalize("books.example.com"))
        assertEquals("https://192.168.1.20:8001", ServerAddress.normalize("  192.168.1.20:8001 "))
    }

    @Test
    fun normalizeStripsTrailingSlashes() {
        assertEquals("https://books.retar.si", ServerAddress.normalize("https://books.retar.si/"))
        assertEquals("https://books.retar.si", ServerAddress.normalize("books.retar.si//"))
    }

    @Test
    fun normalizeKeepsATypedScheme() {
        assertEquals("http://192.168.1.20:8001", ServerAddress.normalize("http://192.168.1.20:8001"))
        assertEquals("https://books.example.com", ServerAddress.normalize("https://books.example.com"))
    }

    @Test
    fun normalizeReturnsEmptyWhenThereIsNoAddressYet() {
        assertEquals("", ServerAddress.normalize(""))
        assertEquals("", ServerAddress.normalize("   "))
        assertEquals("", ServerAddress.normalize("https://"))
        assertEquals("", ServerAddress.normalize("http://"))
    }

    @Test
    fun httpFallbackOnlyForAHostTypedWithoutAScheme() {
        assertEquals("http://192.168.1.20:13378", ServerAddress.httpFallback(" 192.168.1.20:13378/ "))
        assertEquals(null, ServerAddress.httpFallback("https://books.example.com"))
        assertEquals(null, ServerAddress.httpFallback("http://books.example.com"))
        assertEquals(null, ServerAddress.httpFallback("  "))
    }

    @Test
    fun displayHostStripsSchemeAndPath() {
        assertEquals(
            "books.example.com:8001",
            ServerAddress.displayHost("https://books.example.com:8001/library?x=1"),
        )
    }

    @Test
    fun displayHostKeepsHttpSchemeSoPlainServersStandOut() {
        assertEquals(
            "http://192.168.1.20:8001",
            ServerAddress.displayHost("http://192.168.1.20:8001/library"),
        )
        assertTrue(ServerAddress.isInsecure("http://192.168.1.20:8001"))
        assertFalse(ServerAddress.isInsecure("https://books.example.com"))
        assertTrue(ServerAddress.isValid("http://192.168.1.20:8001"))
    }

    @Test
    fun isValidRequiresHttpOrHttpsAndAHost() {
        assertTrue(ServerAddress.isValid("https://books.example.com"))
        assertTrue(ServerAddress.isValid("http://[::1]:8001"))
        assertFalse(ServerAddress.isValid("ftp://books.example.com"))
        assertFalse(ServerAddress.isValid("https://:8001"))
        assertFalse(ServerAddress.isValid("books.example.com"))
        assertFalse(ServerAddress.isValid("https://books example.com"))
    }

    @Test
    fun serverUrlKeepsTheBasePath() {
        assertEquals("https://host/abs/api/x", ServerAddress.serverUrl("https://host/abs", "/api/x"))
        assertEquals("https://host/abs/api/x", ServerAddress.serverUrl("https://host/abs/", "api/x"))
    }

    @Test
    fun serverUrlOnABareHostIsTodaysUrl() {
        assertEquals("http://10.0.2.2:13378/login", ServerAddress.serverUrl("http://10.0.2.2:13378", "/login"))
        assertEquals("http://10.0.2.2:13378/login", ServerAddress.serverUrl("http://10.0.2.2:13378/", "/login"))
    }

    @Test
    fun serverUrlJoinsWithOneSlashAndKeepsAQuery() {
        assertEquals("https://host/api/x?a=1", ServerAddress.serverUrl("https://host/", "/api/x?a=1"))
        assertEquals("https://host/api", ServerAddress.serverUrl("https://host//", "//api"))
        assertEquals("https://host/abs/api/x?tenant=1", ServerAddress.serverUrl("https://host/abs?tenant=1", "/api/x"))
    }

    @Test
    fun `same origin ignores case and a written default port`() {
        assertTrue(ServerAddress.sameOrigin("HTTPS://Books.Example.com", "https://books.example.com"))
        assertTrue(ServerAddress.sameOrigin("https://books.example.com:443/abs", "https://books.example.com/other"))
        assertTrue(ServerAddress.sameOrigin("http://host:80", "http://HOST"))
    }

    @Test
    fun `another scheme or port is another origin`() {
        assertFalse(ServerAddress.sameOrigin("https://host", "http://host"))
        assertFalse(ServerAddress.sameOrigin("https://host:8443", "https://host"))
        assertFalse(ServerAddress.sameOrigin("https://host", "https://other"))
    }

    @Test
    fun `same server also needs the same path and query`() {
        assertTrue(ServerAddress.sameServer("HTTPS://Books.example.com:443/abs/", "https://books.example.com/abs"))
        assertFalse(ServerAddress.sameServer("https://host/abs", "https://host/storyteller"))
        assertFalse(ServerAddress.sameServer("https://host/?a=1", "https://host/?a=2"))
    }

    @Test
    fun hostIsWhatTheTransportConnectsTo() {
        assertEquals("evil.com", ServerAddress.host("http://evil.com#@192.168.1.5"))
        assertEquals("evil.com", ServerAddress.host("http://evil.com?@192.168.1.5/dav/"))
        assertEquals("192.168.1.5", ServerAddress.host("http://rok:pw@192.168.1.5:8080/dav/"))
        assertEquals("books.example.com", ServerAddress.host("https://Books.Example.com/opds"))
        assertEquals(null, ServerAddress.host("not a url"))
    }

    @Test
    fun `an at sign anywhere in an address is secret shaped`() {
        assertTrue(ServerAddress.holdsSecret("https://u:pass@host"))
        assertTrue(ServerAddress.holdsSecret("https://u:pa/ss@host")) // a "/" inside the password
        assertTrue(ServerAddress.holdsSecret("https://host/path@x"))
        assertFalse(ServerAddress.holdsSecret("https://host/audiobookshelf/api"))
    }

    @Test
    fun `a path segment that mixes letters and digits over 16 characters or holds an equals or percent sign is secret shaped`() {
        assertTrue(ServerAddress.holdsSecret("https://host/opds/a1b2c3d4e5f6a7b8")) // 16 characters
        assertTrue(ServerAddress.holdsSecret("https://host/opds/tok.en1234567890ab/feed")) // a dot does not make it a plain word
        assertTrue(ServerAddress.holdsSecret("https://host/feed/key=abc"))
        assertTrue(ServerAddress.holdsSecret("https://host/feed/ab%2Fcd"))
    }

    @Test
    fun `ordinary paths are not secret shaped`() {
        listOf(
            "https://host", "https://host/", "https://host/audiobookshelf", "https://host/opds/v1.2/catalog", "https://host/library/books-2024",
            "http://10.0.2.2:13378", "https://host/a1b2c3d4e5f6a7b", // 15 characters
        ).forEach { assertFalse(ServerAddress.holdsSecret(it), it) }
    }

    // ---- round 4: a synced address is only scheme://host[:port]/path; nothing that could hold a secret outside the path ----

    @Test
    fun `syncable keeps a plain address and its path`() {
        listOf(
            "https://standardebooks.org/feeds/opds", "https://www.gutenberg.org/ebooks.opds/", "http://10.0.2.2:18080/opds", "http://[::1]:8080/opds",
            "https://calibre.example.org/opds", "https://host", "https://host:8443/audiobookshelf/api", "https://host/opds/v1.2/catalog", "https://host/library/books-2024",
        ).forEach { assertEquals(it, ServerAddress.syncable(it), it) }
    }

    @Test
    fun `syncable cuts the query and the fragment and keeps the base`() {
        listOf("https://host/opds?lang=en", "https://host/opds#frag", "https://host/opds?lang=en#frag", "https://host/opds?pw=hunter2", "https://host/opds#?pw=hunter2").forEach {
            assertEquals("https://host/opds", ServerAddress.syncable(it), it)
        }
        assertEquals("https://host", ServerAddress.syncable("https://host?lang=en"))
        assertEquals("https://host:8080", ServerAddress.syncable("https://host:8080#x"))
    }

    @Test
    fun `a query never travels whatever its keys and values look like`() {
        listOf(
            "q={hunter2:searchTerms}", "q={x}hunter2{y}", "q={searchTerms}", "sort=0123456789abcdef0123456789abcdef", "library=${"0123456789abcdef".repeat(4)}",
            "lang=abcd1234-efgh5678-ijkl9012-mnop3456", "lang=en", "page=2", "library_id=0ABC12", "title={searchTerms}", "apikey=SECRET", "x=ab%2Fcd",
        ).let { queries -> assertEquals(emptyList(), queries.filter { ServerAddress.syncable("https://host/opds?$it") != "https://host/opds" }, "query kept") }
    }

    @Test
    fun `an at sign anywhere after the scheme keeps the whole source on the phone`() {
        listOf(
            "https://u:p@host/opds", "https://user:123?x@host", "https://secret?x@host", "https://u:1234#x@host", "https://host:8080#a@b", "https://host?e=a@b.com",
            "https://host:8080?e=a@b.com", "https://u:p@host?e=a@b.com", "https://u:pa/ss@host/feed", "https://host/path@x", "https://u:pa@ss@host/opds", "https://host/opds?x=1#a@b",
            "https://u:p#x@host", "https://u:pa#ss@host/opds", "https://u:pa?ss@host/opds",
        ).let { cases -> assertEquals(emptyList(), cases.filter { ServerAddress.syncable(it) != null }, "synced although it must stay on the phone") }
    }

    @Test
    fun `an authority that is not a plain host and port keeps the source on the phone`() {
        listOf(
            "https://u:pa%40ss@host/opds", "https://ho%73t/opds", "https://host:80a/opds", "https://host:/opds", "https://:80/opds", "https://ho st/opds", "https://host%/opds",
            "https://[::1/opds", "https://[g::1]:8080/opds", "https://ho_st/opds", "https:///opds", "https://host:8080:9/opds", "https://[::1]x/opds",
        ).let { cases -> assertEquals(emptyList(), cases.filter { ServerAddress.syncable(it) != null }, "synced although it must stay on the phone") }
    }

    @Test
    fun `a path segment that could be a token keeps the source on the phone`() {
        listOf(
            "https://host/opds/aB3dE5fG7hJ9kL1mN2pQ/feed", // 20 letters and digits
            "https://host/opds/a1b2c3d4e5f6a7b8", // 16 with both
            "https://host/opds/${"aB3d".repeat(6)}", // 24 with both
            "https://host/c0a8012a-7b2e-4d6f-9a3b-1f2e3d4c5b6a", // a UUID
            "https://host/opds/0123456789abcdef", "https://host/opds/${"a".repeat(16)}", "https://host/opds/${"0".repeat(20)}/feed", // all hex, 16 or more
            "https://host/feed/key=abc", "https://host/feed/ab%2Fcd",
        ).let { cases -> assertEquals(emptyList(), cases.filter { ServerAddress.syncable(it) != null }, "synced although it must stay on the phone") }
        // QA-BUG-1092 kept on purpose: a 15 character mixed segment, and a long plain word, still sync
        assertEquals("https://host/a1b2c3d4e5f6a7b", ServerAddress.syncable("https://host/a1b2c3d4e5f6a7b"))
        assertEquals("https://host/my-very-long-catalogue-name-here", ServerAddress.syncable("https://host/my-very-long-catalogue-name-here"))
    }

    @Test
    fun `syncable leaves out a WebDAV address that names the account in its path`() {
        listOf(
            "https://cloud.example.org/remote.php/dav/files/rok/",
            "https://cloud.example.org/remote.php/dav/files/rok/Books",
            "https://cloud.example.org/nextcloud/remote.php/dav/uploads/rok",
            "https://cloud.example.org/remote.php/DAV/files/rok",
        ).forEach { assertNull(ServerAddress.syncable(it), it) }
        // No user name in these: they still sync.
        listOf(
            "https://cloud.example.org/remote.php/webdav/",
            "https://cloud.example.org/dav/files",
            "https://cloud.example.org/files/rok",
        ).forEach { assertEquals(it, ServerAddress.syncable(it), it) }
    }
}

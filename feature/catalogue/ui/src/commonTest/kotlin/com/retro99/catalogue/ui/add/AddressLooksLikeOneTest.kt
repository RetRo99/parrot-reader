package com.retro99.catalogue.ui.add

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** QA-BUG-2419: Add catalogue stays dimmed only for what cannot be an address; any host-like value is accepted. */
class AddressLooksLikeOneTest {
    @Test
    fun `a bare name or a name with a port is an address`() {
        for (typed in listOf("nas", "abc", "raspberrypi:8080", "192.168.1.5:8080", "[::1]:8080", "localhost", "wikisource.org/opds", " example.com ")) {
            assertTrue(addressLooksLikeOne(typed), typed)
            assertNull(addressProblem(typed), typed)
        }
    }

    @Test
    fun `a name with a scheme of http https or opds is an address`() {
        for (typed in listOf("http://localhost:8080/opds", "http://nas/opds", "HTTPS://books", "opds://nas/opds")) assertTrue(addressLooksLikeOne(typed), typed)
    }

    @Test
    fun `urls with a path a query or a port are addresses`() {
        for (typed in listOf("https://books.example/opds/search?q=alice&page=2", "http://[::1]:8080/opds", "nas:8080/opds", "raspberrypi:8080", "[::1]:8080")) {
            assertTrue(addressLooksLikeOne(typed), typed)
        }
    }

    @Test
    fun `a colon scheme with no slashes is refused as another scheme`() {
        for (typed in listOf("ftp:catalogue", "file:/catalogue", "mailto:x@y", "javascript:alert(1)")) {
            assertFalse(addressLooksLikeOne(typed), typed)
            assertEquals(AddressProblem.WrongScheme, addressProblem(typed), typed)
        }
    }

    @Test
    fun `blank is not an address and has no reason`() {
        assertFalse(addressLooksLikeOne(""))
        assertFalse(addressLooksLikeOne("   "))
        assertNull(addressProblem("   "))
    }

    @Test
    fun `a space inside is refused with a reason`() {
        assertFalse(addressLooksLikeOne("a b"))
        assertEquals(AddressProblem.HasSpaces, addressProblem("my catalogue.org"))
    }

    @Test
    fun `another scheme is refused with a reason`() {
        assertFalse(addressLooksLikeOne("ftp://x"))
        assertEquals(AddressProblem.WrongScheme, addressProblem("ftp://x"))
    }

    @Test
    fun `a scheme with no host is refused`() {
        assertFalse(addressLooksLikeOne("https://"))
        assertFalse(addressLooksLikeOne("https:///opds"))
        assertEquals(AddressProblem.NoHost, addressProblem("https://"))
    }
}

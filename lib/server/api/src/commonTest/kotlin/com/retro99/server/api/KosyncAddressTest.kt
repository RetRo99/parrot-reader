package com.retro99.server.api

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class KosyncAddressTest {
    @Test
    fun `an address keeps its scheme and loses spaces and trailing slashes`() {
        assertEquals("https://sync.example.com", kosyncAddress("  https://sync.example.com/// "))
        assertEquals("http://192.168.1.5:17200", kosyncAddress("http://192.168.1.5:17200/"))
        assertEquals("https://nas.home/kosync", kosyncAddress("https://nas.home/kosync/"))
    }

    @Test
    fun `an address without a scheme gets https`() {
        assertEquals("https://sync.example.com", kosyncAddress("sync.example.com"))
        assertEquals("https://nas.home:8443", kosyncAddress("nas.home:8443/"))
    }

    @Test
    fun `the scheme is lower cased and only http and https are accepted`() {
        assertEquals("http://nas.home", kosyncAddress("HTTP://nas.home"))
        assertNull(kosyncAddress("ftp://nas.home"))
        assertNull(kosyncAddress("file:///etc/passwd"))
        assertNull(kosyncAddress("javascript:alert(1)"))
    }

    @Test
    fun `nothing usable is no address`() {
        assertNull(kosyncAddress(""))
        assertNull(kosyncAddress("   "))
        assertNull(kosyncAddress("https://"))
        assertNull(kosyncAddress("two words"))
        assertNull(kosyncAddress("https://user:secret@nas.home"))
    }

    @Test
    fun `only http is plain`() {
        assertTrue(isPlainHttp("http://nas.home"))
        assertTrue(isPlainHttp("  HTTP://nas.home"))
        assertFalse(isPlainHttp("https://nas.home"))
        assertFalse(isPlainHttp("nas.home"))
        assertFalse(isPlainHttp(""))
    }
}

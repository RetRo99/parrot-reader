package com.retro99.parrot.initializer

import com.retro99.base.server.ServerAddress
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CoverAuthOriginTest {

    @Test
    fun sameSchemeHostAndPortMatches() {
        assertTrue(ServerAddress.sameOrigin("https://books.example.com", "https://books.example.com/api/cover"))
        assertTrue(ServerAddress.sameOrigin("https://Books.Example.com/", "https://books.example.com:443/c"))
        assertTrue(ServerAddress.sameOrigin("http://192.168.1.20:8001", "http://192.168.1.20:8001/c"))
    }

    @Test
    fun httpsServerTokenIsNeverSentOverHttp() {
        assertFalse(ServerAddress.sameOrigin("https://books.example.com", "http://books.example.com/c"))
    }

    @Test
    fun differentPortOrHostDoesNotMatch() {
        assertFalse(ServerAddress.sameOrigin("https://books.example.com", "https://books.example.com:8443/c"))
        assertFalse(ServerAddress.sameOrigin("http://10.0.0.2:8001", "http://10.0.0.2:9000/c"))
        assertFalse(ServerAddress.sameOrigin("https://books.example.com", "https://evil.example.com/c"))
    }
}

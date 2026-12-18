package com.retro99.base.server

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LocalNetworkHostTest {
    @Test
    fun `local hosts in every spelling`() {
        listOf(
            "localhost", "nas.local", "Books.Home.LAN", "192.168.1.20", "192.168.1.20.", "10.0.0.7", "172.16.4.4",
            "169.254.1.1", "127.0.0.1", "[::1]", "0:0:0:0:0:0:0:1", "fd12:3456::1", "fe80::1",
            "::ffff:192.168.1.20", "::ffff:c0a8:114",
        ).forEach { assertTrue(isLocalNetworkHost(it), it) }
    }

    @Test
    fun `public hosts`() {
        listOf("www.gutenberg.org", "172.32.0.1", "192.169.1.1", "2001:db8::1", "::ffff:8.8.8.8", "::ffff:808:808", "")
            .forEach { assertFalse(isLocalNetworkHost(it), it) }
    }

    @Test
    fun `link-local with a zone id is local`() {
        listOf("[fe80::1%25en0]", "fe80::1%en0", "[fe80::1%wlan0]").forEach { assertTrue(isLocalNetworkHost(it), it) }
    }

    // Resolvers read these as 127.0.0.1 or 10.0.0.1, so they must not skip the network question.
    @Test
    fun `numeric hosts that are not a plain dotted quad ask`() {
        listOf("127.1", "0x7f.1", "0x7f.0.0.1", "2130706433", "010.0.0.1", "0177.0.0.1", "10.1", "1.2.3.256")
            .forEach { assertTrue(isLocalNetworkHost(it), it) }
    }

    @Test
    fun `hex-looking names stay names`() {
        listOf("cafe.de", "dead.beef.example", "8.8.8.8", "1.1.1.1").forEach { assertFalse(isLocalNetworkHost(it), it) }
    }

    @Test
    fun `only names ending in local or lan are local names`() {
        listOf("nas.local", "Books.Home.LAN", "nas.local.", "[nas.local]").forEach { assertTrue(isLocalNetworkName(it), it) }
        listOf("localhost", "192.168.1.20", "[::1]", "fd12::1", "www.gutenberg.org", "").forEach { assertFalse(isLocalNetworkName(it), it) }
    }
}

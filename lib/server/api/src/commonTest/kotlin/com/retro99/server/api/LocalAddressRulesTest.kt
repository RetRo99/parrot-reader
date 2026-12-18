package com.retro99.server.api

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LocalAddressRulesTest {
    @Test fun private_and_link_local_ipv4_are_lan_addresses() {
        listOf("10.0.2.2", "10.255.255.255", "172.16.0.1", "172.31.255.1", "192.168.1.10", "169.254.3.4").forEach { assertTrue(isLanHost(it), it) }
    }

    @Test fun public_and_odd_ipv4_are_not() {
        listOf("8.8.8.8", "172.15.0.1", "172.32.0.1", "192.169.1.1", "11.0.0.1", "169.253.0.1", "127.0.0.1", "0.0.0.0", "10.0.0", "10.0.0.256", "1.2.3.4.5").forEach { assertFalse(isLanHost(it), it) }
    }

    @Test fun ipv6_unique_local_and_link_local_only() {
        listOf("fd12:3456::1", "fc00::1", "fe80::1", "[fdff::2]", "febf::1").forEach { assertTrue(isLanHost(it), it) }
        listOf("::1", "2001:db8::1", "::ffff:8.8.8.8", "fec0::1", "fb00::1", "fe00::1").forEach { assertFalse(isLanHost(it), it) }
    }

    @Test fun local_names() {
        listOf("nas.local", "NAS.LAN", "books.home.arpa", "nas.local.").forEach { assertTrue(isLanHost(it), it) }
        listOf("nas", "books.example.com", "local", "lan.example.com", "evil.local.example.com", "").forEach { assertFalse(isLanHost(it), it) }
    }

    @Test fun an_address_is_checked_by_its_host_only() {
        assertTrue(isLanAddress("http://192.168.1.10:13378"))
        assertTrue(isLanAddress("http://[fd00::5]:8080/abs"))
        assertTrue(isLanAddress("https://nas.local/abs"))
        assertFalse(isLanAddress("http://8.8.8.8:13378"))
        // A LAN address in the path or user part is not the host.
        assertFalse(isLanAddress("http://example.com/192.168.1.10"))
        assertFalse(isLanAddress("http://192.168.1.10@evil.example.com/"))
    }

    @Test fun a_typed_address_is_refused_with_its_reason() {
        assertNull(localAddressProblem(normalizeLocalAddress("192.168.1.10:13378")))
        assertEquals(LocalAddressProblem.NotOnTheLocalNetwork, localAddressProblem(normalizeLocalAddress("books.example.com")))
        assertEquals(LocalAddressProblem.NotOnTheLocalNetwork, localAddressProblem(normalizeLocalAddress("https://8.8.8.8")))
        assertEquals(LocalAddressProblem.NotAnAddress, localAddressProblem(normalizeLocalAddress("ftp://192.168.1.10")))
    }

    // 010.0.0.1 is 8.0.0.1 to a resolver that reads a leading zero as octal.
    @Test fun an_octet_with_a_leading_zero_is_not_a_lan_address() {
        listOf("010.0.0.1", "172.016.0.1", "192.168.001.1", "192.168.1.01", "10.0.0.010").forEach { assertFalse(isLanHost(it), it) }
    }

    @Test fun a_backslash_or_a_tail_after_the_host_never_hides_another_host() {
        assertFalse(isLanAddress("http://evil.com\\@192.168.1.1"))
        assertFalse(isLanAddress("http://192.168.1.1\\@evil.com"))
        assertFalse(isLanAddress("http://evil.com#@192.168.1.1"))
        assertFalse(isLanAddress("http://evil.com?@192.168.1.1"))
        assertFalse(isLanAddress("http://evil.com:80@evil2.com/192.168.1.1"))
        assertFalse(isLanAddress("http://010.0.0.1/"))
    }
}

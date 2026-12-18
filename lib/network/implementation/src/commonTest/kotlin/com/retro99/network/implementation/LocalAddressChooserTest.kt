package com.retro99.network.implementation

import com.retro99.server.api.ServerConfig
import com.retro99.server.api.ServerType
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LocalAddressChooserTest {
    private var clock = 0L
    private val probes = mutableListOf<String>()
    private var answer = true
    private val chooser = LocalAddressChooser(probe = { id, local -> probes += "$id $local"; answer }, now = { clock })
    private val local = "http://192.168.1.10:13378"

    @Test fun the_first_request_asks_and_the_next_ones_reuse_the_answer() = runTest {
        assertTrue(chooser.useLocal("s1", local))
        assertTrue(chooser.useLocal("s1", local))
        assertEquals(1, probes.size)
    }

    @Test fun a_yes_is_asked_again_after_five_minutes_and_a_no_after_two() = runTest {
        chooser.useLocal("s1", local)
        clock += LocalAddressChooser.LOCAL_KEEP_MS - 1
        chooser.useLocal("s1", local)
        assertEquals(1, probes.size)
        clock += 1
        chooser.useLocal("s1", local)
        assertEquals(2, probes.size)
        answer = false
        clock += LocalAddressChooser.LOCAL_KEEP_MS
        assertFalse(chooser.useLocal("s1", local))
        clock += LocalAddressChooser.MAIN_KEEP_MS - 1
        assertFalse(chooser.useLocal("s1", local))
        assertEquals(3, probes.size)
        clock += 1
        answer = true
        assertTrue(chooser.useLocal("s1", local))
        assertEquals(4, probes.size)
    }

    @Test fun a_failed_request_and_a_network_change_ask_again_at_once() = runTest {
        chooser.useLocal("s1", local)
        chooser.failed("s1")
        assertNull(chooser.remembered("s1", local))
        answer = false
        assertFalse(chooser.useLocal("s1", local))
        answer = true
        chooser.forgetAll()
        assertTrue(chooser.useLocal("s1", local))
        assertEquals(3, probes.size)
    }

    @Test fun a_changed_local_address_is_asked_not_assumed() = runTest {
        chooser.useLocal("s1", local)
        chooser.useLocal("s1", "http://192.168.1.11:13378")
        assertEquals(2, probes.size)
    }

    @Test fun servers_are_remembered_separately_and_a_probe_that_throws_means_main() = runTest {
        chooser.useLocal("s1", local)
        val broken = LocalAddressChooser(probe = { _, _ -> error("boom") }, now = { clock })
        assertFalse(broken.useLocal("s2", local))
        chooser.useLocal("s2", local)
        assertEquals(2, probes.size)
    }

    @Test fun the_best_server_for_an_address_is_the_one_whose_path_holds_it() {
        fun server(id: String, base: String, local: String? = null) = ServerConfig(id, id, ServerType.Audiobookshelf, base, 0L, localAddress = local)
        val abs = server("abs", "https://host.example/abs")
        val st = server("st", "https://host.example/st", local = "http://10.0.0.2:8001")
        assertEquals("st", bestMatch(listOf(abs, st), "https://host.example/st/api/x")?.id)
        assertEquals("abs", bestMatch(listOf(abs, st), "https://HOST.example:443/abs/api/x")?.id)
        // The local address is not the server's: nothing owns it.
        assertNull(bestMatch(listOf(abs, st), "http://10.0.0.2:8001/api/x"))
        assertNull(bestMatch(listOf(abs, st), "https://other.example/abs/api/x"))
        assertNull(bestMatch(listOf(abs, st), "http://host.example/abs/api/x"))
        // Two servers on one origin: an address under neither belongs to neither.
        assertNull(bestMatch(listOf(abs, st), "https://host.example/other/api/x"))
        // One server on the origin owns the rest of it (a catalogue's download links).
        assertEquals("abs", bestMatch(listOf(abs), "https://host.example/files/x")?.id)
    }

    @Test fun a_path_that_climbs_out_of_one_server_is_not_that_servers() {
        fun server(id: String, base: String) = ServerConfig(id, id, ServerType.Audiobookshelf, base, 0L)
        val abs = server("abs", "https://host.example/abs")
        val opds = server("opds", "https://host.example/opds")
        // Engines resolve dot segments, so these reach /opds/x: ABS's headers must not go with them.
        assertEquals("opds", bestMatch(listOf(abs, opds), "https://host.example/abs/../opds/x")?.id)
        assertEquals("opds", bestMatch(listOf(abs, opds), "https://host.example/abs/%2e%2e/opds/x")?.id)
        assertEquals("opds", bestMatch(listOf(abs, opds), "https://host.example/abs/./../opds/x")?.id)
        // An encoded slash is ambiguous between servers: none owns it.
        assertNull(bestMatch(listOf(abs, opds), "https://host.example/abs%2f..%2fopds/x"))
        assertEquals("abs", bestMatch(listOf(abs, opds), "https://host.example/abs/a/../b")?.id)
    }

    @Test fun an_address_moves_to_the_local_one_keeping_the_rest() {
        assertEquals("http://10.0.0.2:13378/api/items?limit=2", rebase("https://abs.example/api/items?limit=2", "https://abs.example", "http://10.0.0.2:13378"))
        assertEquals("http://10.0.0.2/abs/api/items", rebase("https://host.example/books/api/items", "https://host.example/books", "http://10.0.0.2/abs/"))
        assertEquals("http://10.0.0.2:13378/other?x=1", rebase("https://abs.example/other?x=1", "https://abs.example/books", "http://10.0.0.2:13378"))
    }
}

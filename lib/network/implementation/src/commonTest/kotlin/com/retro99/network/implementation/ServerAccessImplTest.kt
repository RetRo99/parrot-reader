package com.retro99.network.implementation

import com.retro99.server.api.ServerConfig
import com.retro99.server.api.ServerHeader
import com.retro99.server.api.ServerRegistry
import com.retro99.server.api.ServerType
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.HttpClientEngineFactory
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockEngineConfig
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.get
import io.ktor.http.HttpHeaders
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Pins what ServerAccessImpl lets out: no secret to the local address or its probe, only a LAN address, exact server. */
class ServerAccessImplTest {
    private val secret = ServerHeader("CF-Access-Client-Secret", "s3cret")
    private val probes = mutableListOf<io.ktor.client.request.HttpRequestData>()
    private val mainProbes = mutableListOf<io.ktor.client.request.HttpRequestData>()
    private var localAnswer = """{"success":true}"""
    private var mainAnswer: String? = """{"success":true}"""
    private var mainStatus = io.ktor.http.HttpStatusCode.OK

    private fun server(id: String, base: String, local: String? = null, headers: List<ServerHeader> = listOf(secret), type: ServerType = ServerType.Audiobookshelf) =
        ServerConfig(id, id, type, base, 0L, headers = headers, localAddress = local)

    private var onLan = true
    private var changesFlow: Flow<Unit>? = null
    private val networkChanges = kotlinx.coroutines.flow.MutableSharedFlow<Unit>()
    private var resolutions: Map<String, List<String>> = emptyMap()
    private var hangingNames: Set<String> = emptySet()
    private val network = object : LocalNetwork {
        override fun allowsLocalAddress() = onLan
        override val changes: Flow<Unit> get() = changesFlow ?: networkChanges
        override suspend fun resolve(host: String): List<String> {
            if (host in hangingNames) kotlinx.coroutines.awaitCancellation()
            return resolutions[host].orEmpty()
        }
    }

    private fun access(vararg servers: ServerConfig): ServerAccessImpl {
        val registry = object : ServerRegistry {
            override fun observeAllServers(): Flow<List<ServerConfig>> = flowOf(servers.toList())
            override suspend fun getAllServers() = servers.toList()
            override suspend fun addServer(name: String, type: ServerType, baseUrl: String, instanceIds: List<String>): ServerConfig = TODO()
            override suspend fun addServerWithId(id: String, name: String, type: ServerType, baseUrl: String): ServerConfig = TODO()
            override suspend fun updateServer(config: ServerConfig) = TODO()
            override suspend fun removeServer(serverId: String) = TODO()
            override suspend fun getServer(serverId: String) = servers.firstOrNull { it.id == serverId }
            override fun observeAllAuthStates() = TODO()
            override fun observeAuthState(serverId: String) = TODO()
            override suspend fun isAuthenticated(serverId: String) = TODO()
            override fun observeAuthenticatedServers() = TODO()
            override suspend fun getAuthenticatedServers() = TODO()
            override suspend fun saveCredentials(credentials: com.retro99.server.api.ServerCredentials) = TODO()
            override suspend fun getCredentials(serverId: String) = TODO()
            override suspend fun clearCredentials(serverId: String) = TODO()
            override suspend fun clearAllCredentials() = TODO()
            override suspend fun deactivateServer(serverId: String) = TODO()
        }
        val engine = object : HttpClientEngineFactory<MockEngineConfig> {
            override fun create(block: MockEngineConfig.() -> Unit): HttpClientEngine =
                MockEngine { request ->
                    if (request.url.host.endsWith(".example")) {
                        mainProbes += request
                        mainAnswer?.let { respond(it, mainStatus) } ?: throw kotlinx.io.IOException("Failed to connect to abs.example")
                    } else {
                        probes += request
                        respond(localAnswer)
                    }
                }
        }
        return ServerAccessImpl(engine, lazyOf(registry), network, monitorPause = { kotlinx.coroutines.yield() })
    }

    @Test fun the_reachability_probe_carries_no_headers_and_no_authorization() = runTest {
        val access = access(server("s1", "https://abs.example", local = "http://192.168.1.10:13378"))
        access.forRequest("https://abs.example/api/me")
        val probe = probes.single()
        assertEquals("http://192.168.1.10:13378/ping", probe.url.toString())
        assertEquals(null, probe.headers[secret.name])
        assertEquals(null, probe.headers[HttpHeaders.Authorization])
    }

    @Test fun a_request_moved_to_the_local_address_carries_no_custom_headers() = runTest {
        val access = access(server("s1", "https://abs.example", local = "http://192.168.1.10:13378"))
        val routed = access.forRequest("https://abs.example/api/me")
        assertEquals("http://192.168.1.10:13378/api/me", routed.url)
        assertEquals(emptyList(), routed.headers)
    }

    @Test fun a_request_to_the_local_address_itself_carries_no_custom_headers() = runTest {
        val access = access(server("s1", "https://abs.example", local = "http://192.168.1.10:13378"))
        assertEquals(emptyList(), access.forRequest("http://192.168.1.10:13378/api/me").headers)
    }

    @Test fun a_local_address_that_is_not_a_lan_address_is_never_used_or_probed() = runTest {
        val access = access(server("s1", "https://abs.example", local = "http://8.8.8.8:13378"))
        val routed = access.forRequest("https://abs.example/api/me")
        assertEquals("https://abs.example/api/me", routed.url)
        assertEquals(listOf(secret), routed.headers)
        assertTrue(probes.isEmpty())
    }

    @Test fun headers_go_only_to_the_server_whose_path_holds_the_address() = runTest {
        val other = ServerHeader("X-Other", "o")
        val access = access(
            server("abs", "https://host.example/abs", headers = listOf(secret)),
            server("st", "https://host.example/st", headers = listOf(other), type = ServerType.Storyteller),
        )
        assertEquals(listOf(other), access.forRequest("https://host.example/st/api/x").headers)
        assertEquals(listOf(secret), access.forRequest("https://host.example/abs/api/x").headers)
        assertFalse(access.forRequest("https://host.example/elsewhere/x").headers.isNotEmpty())
    }

    @Test fun mobile_data_uses_the_main_address_without_asking_the_local_one() = runTest {
        onLan = false
        val access = access(server("s1", "https://abs.example", local = "http://192.168.1.10:13378"))
        val routed = access.forRequest("https://abs.example/api/me")
        assertEquals("https://abs.example/api/me", routed.url)
        assertEquals(listOf(secret), routed.headers)
        assertTrue(probes.isEmpty())
    }

    @Test fun a_lan_address_is_used_on_wifi_and_the_headers_stay_for_the_main_address() = runTest {
        val access = access(server("s1", "https://abs.example", local = "http://192.168.1.10:13378"))
        val routed = access.forRequest("https://abs.example/api/me")
        assertEquals(listOf(secret), routed.mainHeaders)
        assertEquals("https://abs.example/api/me", routed.mainUrl)
        assertEquals("s1", routed.localOf)
    }

    @Test fun a_server_being_added_gets_its_headers_inside_the_pending_context() = runTest {
        val access = access()
        assertEquals(emptyList(), access.forRequest("https://abs.example/login").headers)
        val pending = com.retro99.server.api.pendingServerAccess(ServerType.Audiobookshelf, "https://abs.example", listOf(secret), null)
        val routed = kotlinx.coroutines.withContext(pending) { access.forRequest("https://abs.example/login") }
        assertEquals(listOf(secret), routed.headers)
        assertEquals(emptyList(), access.forRequest("https://abs.example/login").headers)
    }

    @Test fun changing_the_local_address_never_moves_the_headers_to_it() = runTest {
        val access = access(server("s1", "https://abs.example", local = "http://192.168.1.11:13378"))
        assertEquals(emptyList(), access.forRequest("http://192.168.1.10:13378/api/me").headers)
        assertEquals(emptyList(), access.forRequest("http://192.168.1.11:13378/api/me").headers)
    }

    @Test fun a_network_change_asks_the_local_address_again() = runTest {
        val access = access(server("s1", "https://abs.example", local = "http://192.168.1.10:13378"))
        access.forRequest("https://abs.example/api/me")
        access.forRequest("https://abs.example/api/me")
        assertEquals(1, probes.size)
        // Real time: the access listens on its own scope.
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            kotlinx.coroutines.withTimeout(5_000) { networkChanges.subscriptionCount.first { it > 0 } }
            networkChanges.emit(Unit)
            kotlinx.coroutines.delay(300)
        }
        access.forRequest("https://abs.example/api/me")
        assertEquals(2, probes.size)
    }

    @Test fun wifi_and_ethernet_count_and_mobile_data_never_does() {
        assertTrue(isLocalCapableNetwork(wifi = true, ethernet = false, cellular = false))
        assertTrue(isLocalCapableNetwork(wifi = false, ethernet = true, cellular = false))
        assertFalse(isLocalCapableNetwork(wifi = false, ethernet = false, cellular = true))
        assertFalse(isLocalCapableNetwork(wifi = false, ethernet = false, cellular = false))
        // A VPN over mobile data reports both.
        assertFalse(isLocalCapableNetwork(wifi = true, ethernet = false, cellular = true))
    }

    @Test fun a_network_monitor_that_fails_does_not_break_the_routing() = runTest {
        changesFlow = kotlinx.coroutines.flow.flow { throw IllegalStateException("no connectivity service") }
        val access = access(server("s1", "https://abs.example", local = "http://192.168.1.10:13378"))
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { kotlinx.coroutines.delay(200) }
        assertEquals("http://192.168.1.10:13378/api/me", access.forRequest("https://abs.example/api/me").url)
    }

    @Test fun a_network_monitor_that_failed_is_started_again_and_still_forgets_answers() = runTest {
        var starts = 0
        changesFlow = kotlinx.coroutines.flow.flow {
            starts++
            if (starts == 1) throw IllegalStateException("connectivity service died")
            networkChanges.collect { emit(it) }
        }
        val access = access(server("s1", "https://abs.example", local = "http://192.168.1.10:13378"))
        access.forRequest("https://abs.example/api/me")
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            kotlinx.coroutines.withTimeout(60_000) { networkChanges.subscriptionCount.first { it > 0 } }
            networkChanges.emit(Unit)
            // The access forgets on its own thread: ask until it has (a cached answer sends no probe).
            kotlinx.coroutines.withTimeout(60_000) {
                while (probes.size < 2) { access.forRequest("https://abs.example/api/me"); kotlinx.coroutines.delay(20) }
            }
        }
        assertEquals(2, probes.size)
    }

    // ABS with headers and an OPDS catalogue without, one host: the catalogue is nobody's to give ABS's headers to.
    @Test fun a_server_without_headers_on_the_same_origin_is_not_given_the_headers_or_local_address_of_another() = runTest {
        val access = access(
            server("abs", "https://h.example/abs", local = "http://192.168.1.10:13378", headers = listOf(secret)),
            server("opds", "https://h.example/opds", headers = emptyList(), type = ServerType.Opds),
        )
        val routed = access.forRequest("https://h.example/opds/feed")
        assertEquals("https://h.example/opds/feed", routed.url)
        assertEquals(emptyList(), routed.headers)
        assertEquals(null, routed.localOf)
        assertEquals(emptyList(), access.forRequest("https://h.example/elsewhere").headers)
        assertEquals(listOf(secret), access.forRequest("https://h.example/abs/api/me").mainHeaders)
    }

    @Test fun a_single_server_on_its_origin_owns_the_rest_of_it() = runTest {
        val access = access(server("abs", "https://h.example/abs", headers = listOf(secret)))
        assertEquals(listOf(secret), access.forRequest("https://h.example/downloads/book.epub").headers)
    }

    @Test fun a_name_that_resolves_to_a_private_address_is_used_as_local() = runTest {
        resolutions = mapOf("nas.local" to listOf("192.168.1.5"))
        val access = access(server("s1", "https://abs.example", local = "http://nas.local:13378"))
        assertEquals("http://nas.local:13378/api/me", access.forRequest("https://abs.example/api/me").url)
    }

    @Test fun a_local_name_that_resolves_to_a_public_address_is_never_used_or_probed() = runTest {
        resolutions = mapOf("evil.com.lan" to listOf("8.8.8.8"))
        val access = access(server("s1", "https://abs.example", local = "http://evil.com.lan:13378"))
        assertEquals("https://abs.example/api/me", access.forRequest("https://abs.example/api/me").url)
        assertTrue(probes.isEmpty())
    }

    @Test fun every_address_of_a_local_name_must_be_private() = runTest {
        resolutions = mapOf("nas.local" to listOf("192.168.1.5", "8.8.8.8"))
        val access = access(server("s1", "https://abs.example", local = "http://nas.local:13378"))
        assertEquals("https://abs.example/api/me", access.forRequest("https://abs.example/api/me").url)
        assertTrue(probes.isEmpty())
    }

    @Test fun a_name_lookup_that_never_answers_gives_up_and_uses_the_main_address() = runTest {
        hangingNames = setOf("nas.local")
        val access = access(server("s1", "https://abs.example", local = "http://nas.local:13378"))
        assertEquals("https://abs.example/api/me", access.forRequest("https://abs.example/api/me").url)
        assertTrue(probes.isEmpty())
    }

    @Test fun a_local_name_that_does_not_resolve_is_not_used() = runTest {
        val access = access(server("s1", "https://abs.example", local = "http://nas.local:13378"))
        assertEquals("https://abs.example/api/me", access.forRequest("https://abs.example/api/me").url)
        assertTrue(probes.isEmpty())
    }

    @Test fun pending_servers_with_different_addresses_do_not_share_a_probe_answer() = runTest {
        val access = access()
        val local = "http://192.168.1.10:13378"
        kotlinx.coroutines.withContext(com.retro99.server.api.pendingServerAccess(ServerType.Audiobookshelf, "https://a.example", listOf(secret), local)) { access.forRequest("https://a.example/x") }
        kotlinx.coroutines.withContext(com.retro99.server.api.pendingServerAccess(ServerType.Audiobookshelf, "https://b.example", listOf(secret), local)) { access.forRequest("https://b.example/x") }
        assertEquals(2, probes.size)
    }

    @Test fun a_pending_servers_probe_answer_is_dropped_when_the_add_ends() = runTest {
        val access = access()
        val local = "http://192.168.1.10:13378"
        com.retro99.server.api.withPendingServerAccess(ServerType.Audiobookshelf, "https://a.example", listOf(secret), local) {
            access.forRequest("https://a.example/x")
            access.forRequest("https://a.example/y")
        }
        assertEquals(1, probes.size)
        com.retro99.server.api.withPendingServerAccess(ServerType.Audiobookshelf, "https://a.example", listOf(secret), local) { access.forRequest("https://a.example/x") }
        assertEquals(2, probes.size)
    }

    // QA-BUG-0370: on another Wi-Fi a private host that merely answers the path must not be taken for the server.
    @Test fun a_private_host_that_answers_differently_from_the_main_address_is_not_the_server() = runTest {
        localAnswer = "<html>router login</html>"
        val access = access(server("s1", "https://abs.example", local = "http://192.168.1.10:13378"))
        val routed = access.forRequest("https://abs.example/api/me")
        assertEquals("https://abs.example/api/me", routed.url)
        assertEquals(listOf(secret), routed.headers)
        assertEquals(null, routed.localOf)
    }

    @Test fun the_main_address_is_asked_the_same_path_with_its_headers_and_the_local_one_never_gets_them() = runTest {
        val access = access(server("s1", "https://abs.example", local = "http://192.168.1.10:13378"))
        access.forRequest("https://abs.example/api/me")
        assertEquals("https://abs.example/ping", mainProbes.single().url.toString())
        assertEquals("s3cret", mainProbes.single().headers[secret.name])
        assertEquals(null, probes.single().headers[secret.name])
    }

    @Test fun an_answer_that_differs_only_in_white_space_is_still_the_server() = runTest {
        localAnswer = """{"success":true} """
        val access = access(server("s1", "https://abs.example", local = "http://192.168.1.10:13378"))
        assertEquals("http://192.168.1.10:13378/api/me", access.forRequest("https://abs.example/api/me").url)
    }

    @Test fun a_main_address_that_cannot_be_reached_leaves_the_local_one_on_its_own_answer() = runTest {
        mainAnswer = null
        val access = access(server("s1", "https://abs.example", local = "http://192.168.1.10:13378"))
        assertEquals("http://192.168.1.10:13378/api/me", access.forRequest("https://abs.example/api/me").url)
    }

    @Test fun a_catalogue_is_not_compared_with_the_main_address() = runTest {
        localAnswer = "<feed/>"
        mainAnswer = "<other/>"
        val access = access(server("s1", "https://opds.example", local = "http://192.168.1.10:8080", type = ServerType.Opds))
        assertEquals("http://192.168.1.10:8080/api/me", access.forRequest("https://opds.example/api/me").url)
        assertTrue(mainProbes.isEmpty())
    }

    @Test fun a_main_address_that_answers_with_an_error_does_not_vouch_for_the_local_one() = runTest {
        for (status in listOf(401, 403, 404, 500, 503)) {
            mainStatus = io.ktor.http.HttpStatusCode.fromValue(status)
            val access = access(server("s$status", "https://abs.example", local = "http://192.168.1.10:13378"))
            val routed = access.forRequest("https://abs.example/api/me")
            assertEquals("https://abs.example/api/me", routed.url, "main answered $status")
        }
    }

    @Test fun a_probe_reads_only_the_start_of_a_long_answer() = runTest {
        val same = "x".repeat(PROBE_BODY_MAX.toInt())
        localAnswer = same + "y".repeat(5_000_000)
        mainAnswer = same + "z"
        val access = access(server("s1", "https://abs.example", local = "http://192.168.1.10:13378"))
        assertEquals("http://192.168.1.10:13378/api/me", access.forRequest("https://abs.example/api/me").url)
    }

    // QA-BUG-0369
    @Test fun a_network_watch_that_emits_once_and_throws_keeps_backing_off() = runTest {
        val pauses = mutableListOf<Long>()
        val flaky = kotlinx.coroutines.flow.flow<Unit> { emit(Unit); error("monitor broke") }
        kotlin.test.assertFailsWith<kotlinx.coroutines.CancellationException> {
            watchNetwork(flaky, {}, pauseFor = { pauses += it; if (pauses.size == 7) throw kotlinx.coroutines.CancellationException("stop") }, now = { 0L })
        }
        assertEquals(listOf(500L, 1_000L, 2_000L, 4_000L, 8_000L, 16_000L, 30_000L), pauses)
    }

    @Test fun a_network_watch_that_held_for_a_while_restarts_at_the_short_pause() = runTest {
        val pauses = mutableListOf<Long>()
        var clock = 0L
        var runs = 0
        val flow = kotlinx.coroutines.flow.flow<Unit> { runs++; if (runs == 3) clock += MONITOR_STABLE_MS; error("monitor broke") }
        kotlin.test.assertFailsWith<kotlinx.coroutines.CancellationException> {
            watchNetwork(flow, {}, pauseFor = { pauses += it; if (pauses.size == 4) throw kotlinx.coroutines.CancellationException("stop") }, now = { clock })
        }
        assertEquals(listOf(500L, 1_000L, 500L, 1_000L), pauses)
    }

    @Test fun a_network_watch_forgets_answers_on_every_change() = runTest {
        var forgotten = 0
        watchNetwork(flowOf(Unit, Unit), { forgotten++ })
        assertEquals(2, forgotten)
    }

    // The Libraries reachability check asks a saved server's address through the same client plugin: a proxy that
    // answers only with the saved header must see it, on the main address, whether or not a local address is set.
    private fun checkClient(vararg servers: ServerConfig, status: io.ktor.http.HttpStatusCode, seen: MutableList<String?>) =
        io.ktor.client.HttpClient(MockEngine { request ->
            seen += request.headers[secret.name]
            if (request.headers[secret.name] == secret.value) respond("""{"success":true}""") else respond("", status)
        }) { installServerAccess(access(*servers)) }

    @Test fun a_saved_servers_check_carries_its_header_so_a_server_that_answers_only_with_it_answers() = runTest {
        val seen = mutableListOf<String?>()
        val response = checkClient(server("s1", "https://abs.example"), status = io.ktor.http.HttpStatusCode.Forbidden, seen = seen)
            .get("https://abs.example/ping")
        assertTrue(response.status.value == 200)
        assertEquals(listOf<String?>(secret.value), seen)
    }

    @Test fun a_saved_servers_check_gets_200_with_the_header_where_a_login_proxy_says_401_without_it() = runTest {
        val seen = mutableListOf<String?>()
        val client = checkClient(server("s1", "https://abs.example", local = "http://192.168.1.10:13378"), status = io.ktor.http.HttpStatusCode.Unauthorized, seen = seen)
        onLan = false // a local address is not used off the home Wi-Fi: the main address, with the header
        assertEquals(200, client.get("https://abs.example/ping").status.value)
        assertEquals(listOf<String?>(secret.value), seen)
    }
}

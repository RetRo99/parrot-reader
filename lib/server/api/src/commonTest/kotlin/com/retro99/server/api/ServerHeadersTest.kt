package com.retro99.server.api

import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ServerHeadersTest {
    private fun problem(name: String, value: String = "v", type: ServerType = ServerType.Audiobookshelf, browser: Boolean = false, existing: List<ServerHeader> = emptyList()) =
        ServerHeaders.problemWith(existing, ServerHeader(name, value), type, browser)

    @Test fun a_complete_typed_row_is_kept_when_saving() {
        val old = listOf(ServerHeader("A", "1"))
        val r = ServerHeaders.withTyped(old, " X-Parrot-Test ", " open-sesame ", ServerType.Audiobookshelf, false)
        assertNull(r.problem)
        assertEquals(old + ServerHeader("X-Parrot-Test", "open-sesame"), r.headers)
    }

    @Test fun an_empty_typed_row_changes_nothing() {
        val old = listOf(ServerHeader("A", "1"))
        val r = ServerHeaders.withTyped(old, " ", "", ServerType.Audiobookshelf, false)
        assertNull(r.problem)
        assertEquals(old, r.headers)
    }

    @Test fun a_half_typed_row_is_an_error_not_dropped() {
        assertEquals(HeaderProblem.ValueEmpty, ServerHeaders.withTyped(emptyList(), "X-Test", "", ServerType.Opds, false).problem)
        assertEquals(HeaderProblem.NameEmpty, ServerHeaders.withTyped(emptyList(), "", "v", ServerType.Opds, false).problem)
    }

    @Test fun ordinary_proxy_headers_are_accepted_for_every_supported_type() {
        for (type in listOf(ServerType.Audiobookshelf, ServerType.Storyteller, ServerType.Opds, ServerType.Kosync)) {
            assertNull(problem("CF-Access-Client-Id", "abc.access", type), "$type")
            assertNull(problem("X-Authentik-Token", "t0ken-value_1", type), "$type")
        }
    }

    @Test fun the_headers_parrot_controls_are_refused_in_any_case() {
        for (name in listOf("Host", "host", "Content-Length", "Content-Type", "Transfer-Encoding", "Connection", "Range")) {
            assertIs<HeaderProblem.Reserved>(problem(name), name)
        }
    }

    @Test fun authorization_is_refused_where_the_server_type_uses_it() {
        for (type in listOf(ServerType.Audiobookshelf, ServerType.Storyteller, ServerType.Opds)) {
            assertEquals(HeaderProblem.Reserved("Authorization"), problem("Authorization", "Basic abc", type), "$type")
        }
        // KOReader sync authenticates with x-auth-user and x-auth-key: a basic-auth proxy may use Authorization.
        assertNull(problem("Authorization", "Basic abc", ServerType.Kosync))
    }

    @Test fun kosync_refuses_its_own_headers() {
        for (name in listOf("x-auth-user", "X-Auth-Key", "Accept")) assertIs<HeaderProblem.Reserved>(problem(name, type = ServerType.Kosync), name)
        assertNull(problem("x-auth-user", type = ServerType.Audiobookshelf))
    }

    @Test fun a_browser_refuses_more_names_than_the_apps_do() {
        for (name in listOf("Cookie", "Origin", "Referer", "Sec-Fetch-Mode", "Proxy-Authorization", "Via")) {
            assertNull(problem(name), "app $name")
            assertIs<HeaderProblem.BrowserForbidden>(problem(name, browser = true), "web $name")
        }
        assertNull(problem("CF-Access-Client-Secret", browser = true))
    }

    @Test fun names_and_values_must_be_plain_header_text() {
        assertEquals(HeaderProblem.NameEmpty, problem(""))
        assertEquals(HeaderProblem.NameInvalid, problem("Bad Name"))
        assertEquals(HeaderProblem.NameInvalid, problem("Bad:Name"))
        assertEquals(HeaderProblem.NameTooLong, problem("a".repeat(65)))
        assertEquals(HeaderProblem.ValueEmpty, problem("X-A", ""))
        assertEquals(HeaderProblem.ValueInvalid, problem("X-A", "line1\r\nX-Injected: 1"))
        assertEquals(HeaderProblem.ValueInvalid, problem("X-A", "café"))
        assertEquals(HeaderProblem.ValueTooLong, problem("X-A", "v".repeat(2001)))
    }

    @Test fun a_name_twice_in_any_case_and_more_than_the_limit_are_refused() {
        val one = listOf(ServerHeader("X-Token", "1"))
        assertEquals(HeaderProblem.Duplicate("x-token"), problem("x-token", existing = one))
        val full = List(ServerHeaders.MAX_HEADERS) { ServerHeader("X-H$it", "v") }
        assertEquals(HeaderProblem.TooMany, problem("X-One-More", existing = full))
        assertNull(ServerHeaders.check(full, ServerType.Audiobookshelf, browser = false))
        assertEquals(HeaderProblem.Duplicate("X-H1"), ServerHeaders.check(full + ServerHeader("X-H1", "w"), ServerType.Audiobookshelf, false))
    }

    @Test fun a_header_never_prints_its_value() {
        val header = ServerHeader("CF-Access-Client-Secret", "s3cret-value")
        assertFalse("s3cret-value" in header.toString())
        val config = ServerConfig("id", "Home", ServerType.Audiobookshelf, "https://abs.example", 0L, headers = listOf(header))
        assertFalse("s3cret-value" in config.toString(), config.toString())
    }

    @Test fun servers_saved_before_the_two_fields_still_read_and_new_ones_round_trip() {
        val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }
        val old = """{"id":"a","name":"Home","type":"${ServerType.Audiobookshelf.identifier}","baseUrl":"https://h.example","addedAt":1}"""
        val decoded = json.decodeFromString(ServerConfig.serializer(), old)
        assertTrue(decoded.headers.isEmpty())
        assertNull(decoded.localAddress)
        val withBoth = decoded.copy(headers = listOf(ServerHeader("X-A", "1")), localAddress = "http://192.168.1.10:13378")
        assertEquals(withBoth, json.decodeFromString(ServerConfig.serializer(), json.encodeToString(ServerConfig.serializer(), withBoth)))
    }

    @Test fun local_addresses_are_http_or_https_and_a_bare_host_is_plain_http() {
        assertEquals("http://192.168.1.10:13378", normalizeLocalAddress(" 192.168.1.10:13378/ "))
        assertEquals("https://abs.lan", normalizeLocalAddress("https://abs.lan"))
        assertNull(normalizeLocalAddress(""))
        assertNull(normalizeLocalAddress("ftp://abs.lan"))
        assertNull(normalizeLocalAddress("http://"))
    }
}

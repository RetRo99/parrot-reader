package com.retro99.server.kosync

import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import kotlin.test.fail
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * Opt-in: runs only when `KOSYNC_TEST_URL` names a running LOCAL kosync server
 * (`scripts/kosync-test/start.sh`, `http://localhost:17200`). It creates a throw-away user, never
 * touches a public server, and is skipped (not failed) when the variable is unset.
 */
class KosyncLocalServerIntegrationTest {
    private val baseUrl: String? = System.getenv("KOSYNC_TEST_URL")?.takeIf { it.isNotBlank() }

    private fun api(url: String) = KosyncApi(
        HttpClient(OkHttp) { install(HttpTimeout) { requestTimeoutMillis = 15_000 } },
        url,
    )

    @Test
    fun registers_authenticates_puts_and_gets_progress_for_a_fixture_book() = runBlocking {
        val url = baseUrl
        assumeTrue("KOSYNC_TEST_URL not set: integration test skipped", url != null)
        // Only ever a local server: a public host here would mean registering users on it. A set but non-local
        // value is an error, not a skip.
        localKosyncUrlProblem(url!!)?.let { problem -> fail(problem) }
        val api = api(url)
        val user = "r4it${kotlin.random.Random.nextLong(100000000, 999999999)}"
        val key = kosyncKey("throw-away $user")
        val auth = KosyncAuth(user, key)
        // pd-short.pdf from docs/release-1.0/kosync-fixtures: KOReader's own partial MD5 of that file.
        val document = "9c8d6fe49b76f8639cba80fb884fa32a"

        assertIs<KosyncResult.Success<Unit>>(api.healthcheck())
        assertEquals(user, assertIs<KosyncResult.Success<String>>(api.register(user, key)).value)
        assertEquals(KosyncError.UserExists, assertIs<KosyncResult.Failure>(api.register(user, key)).error)
        assertIs<KosyncResult.Success<Unit>>(api.authenticate(auth))
        assertEquals(KosyncError.Unauthorized, assertIs<KosyncResult.Failure>(api.authenticate(KosyncAuth(user, kosyncKey("wrong")))).error)

        assertNull(assertIs<KosyncResult.Success<KosyncRemoteProgress?>>(api.getProgress(auth, document)).value)

        val ack = assertIs<KosyncResult.Success<KosyncAck>>(api.putProgress(auth, KosyncPutProgress(document, "3", 0.6, "Parrot test", "parrot-it-1"))).value
        assertEquals(document, ack.document)
        assertNotNull(ack.timestamp)
        val stored = assertNotNull(assertIs<KosyncResult.Success<KosyncRemoteProgress?>>(api.getProgress(auth, document)).value)
        assertEquals("3", stored.progress)
        assertEquals(0.6, stored.percentage)
        assertEquals("Parrot test", stored.device)
        assertEquals("parrot-it-1", stored.deviceId)

        val epub = "/body/DocFragment[2]/body/div/p[1]/text().12"
        assertIs<KosyncResult.Success<KosyncAck>>(api.putProgress(auth, KosyncPutProgress(document, epub, 0.4, "Parrot test", "parrot-it-1")))
        assertEquals(epub, assertNotNull(assertIs<KosyncResult.Success<KosyncRemoteProgress?>>(api.getProgress(auth, document)).value).progress)

        assertEquals(KosyncError.Unauthorized, assertIs<KosyncResult.Failure>(api.getProgress(KosyncAuth(user, kosyncKey("wrong")), document)).error)
        Unit
    }
}

/**
 * Null when [url] is an http(s) URL whose host is exactly `localhost` or `127.0.0.1`; otherwise why the
 * integration test refuses it. Parsed, so `localhost.evil.example`, `localhost@evil.example` and
 * `evil.example/localhost` do not pass.
 */
internal fun localKosyncUrlProblem(url: String): String? {
    // Ktor reads a string without a scheme as http://localhost, so the scheme must be typed.
    if (!Regex("^https?://", RegexOption.IGNORE_CASE).containsMatchIn(url.trim())) {
        return "KOSYNC_TEST_URL must start with http:// or https://: refusing to run against it"
    }
    val parsed = try {
        io.ktor.http.Url(url.trim())
    } catch (e: Exception) {
        return "KOSYNC_TEST_URL is not a URL: refusing to run against it"
    }
    if (parsed.protocol.name != "http" && parsed.protocol.name != "https") {
        return "KOSYNC_TEST_URL must be http(s): refusing to run against ${parsed.protocol.name}"
    }
    if (url.substringAfter("://").substringBefore('/').contains('@')) {
        return "KOSYNC_TEST_URL must not carry user info: refusing to run against ${parsed.host}"
    }
    if (parsed.host.lowercase() != "localhost" && parsed.host != "127.0.0.1") {
        return "KOSYNC_TEST_URL must be a LOCAL kosync server (host localhost or 127.0.0.1, scripts/kosync-test/start.sh), not ${parsed.host}: this test registers users"
    }
    return null
}

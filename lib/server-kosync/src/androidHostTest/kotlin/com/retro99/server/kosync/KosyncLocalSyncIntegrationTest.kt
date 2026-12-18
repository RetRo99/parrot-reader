package com.retro99.server.kosync

import com.retro99.epub.api.XPointerRung
import com.retro99.server.api.ServerCredentials
import com.retro99.sync.domain.SyncResult
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.fail

/**
 * Opt-in like [KosyncLocalServerIntegrationTest]: with `KOSYNC_TEST_URL` naming the LOCAL kosync server, the adapter, the real engine
 * and the real API client run against it: a close pushes, another device's place is taken on open, an older one is asked about.
 * Only the databases, the file and the EPUB converter are fakes.
 */
class KosyncLocalSyncIntegrationTest {
    private val baseUrl: String? = System.getenv("KOSYNC_TEST_URL")?.takeIf { it.isNotBlank() }

    @Test
    fun a_close_pushes_and_another_devices_place_is_taken_or_asked_about() = runBlocking {
        val url = baseUrl
        assumeTrue("KOSYNC_TEST_URL not set: integration test skipped", url != null)
        localKosyncUrlProblem(url!!)?.let { problem -> fail(problem) }
        val client = { HttpClient(OkHttp) { install(HttpTimeout) { requestTimeoutMillis = 15_000 } } }
        val api = KosyncApi(client(), url)
        val user = "r5it${kotlin.random.Random.nextLong(100000000, 999999999)}"
        val key = kosyncKey("throw-away $user")
        val auth = KosyncAuth(user, key)
        assertIs<KosyncResult.Success<String>>(api.register(user, key))

        val phone = KosyncInstall(
            FakeKosyncServer(), "parrot-r5it", baseUrl = url, clientFactory = client,
            account = ServerCredentials(serverId = SERVER_ID, username = user, accessToken = key),
        )
        suspend fun koreaderPut(progress: String, percentage: Double) =
            assertIs<KosyncResult.Success<KosyncAck>>(api.putProgress(auth, KosyncPutProgress(BOOK_DOC, progress, percentage, "Kobo Clara", "kobo-r5it")))

        // 1. Close: the place is pushed and shows on the server under this install's id.
        phone.read("ch2.xhtml", 0.5, "2026-11-12T10:00:00Z")
        assertIs<SyncResult.Completed>(phone.close())
        val pushed = assertNotNull(assertIs<KosyncResult.Success<KosyncRemoteProgress?>>(api.getProgress(auth, BOOK_DOC)).value)
        assertEquals("/body/DocFragment[2]/body/p[3]/text().0", pushed.progress)
        assertEquals("parrot-r5it", pushed.deviceId)
        assertEquals(0.375, pushed.percentage)

        // 2. Another device reads on: open takes it, nothing is queued to go back.
        koreaderPut("/body/DocFragment[3]/body/p[4]/text().0", 0.6)
        phone.converter.toParrotAnswer = placeAnswer("ch3.xhtml", 0.5, XPointerRung.Full)
        assertIs<SyncResult.Completed>(phone.open())
        assertEquals("ch3.xhtml", phone.positions.local.getValue(BOOK_ID).locatorHref)
        assertEquals(emptyList(), phone.outbox.rows)

        // 3. It goes back to an earlier chapter: open asks, both places are kept.
        koreaderPut("/body/DocFragment[1]/body/p[1]/text().0", 0.05)
        phone.converter.toParrotAnswer = placeAnswer("ch1.xhtml", 0.1, XPointerRung.Full)
        assertIs<SyncResult.Completed>(phone.open())
        assertEquals("ch3.xhtml", phone.positions.local.getValue(BOOK_ID).locatorHref)
        assertEquals("ch1.xhtml", phone.positions.remote.getValue(BOOK_ID).locatorHref)
    }
}

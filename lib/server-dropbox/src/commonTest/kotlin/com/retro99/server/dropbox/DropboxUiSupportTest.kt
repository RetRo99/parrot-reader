package com.retro99.server.dropbox

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The picker's folder source and the scan runner the screens watch. */
class DropboxUiSupportTest {
    private fun Harness.picker() = DropboxPickerSource({ library }, states)

    @Test
    fun `the picker lists folders`() = runTest {
        val h = Harness()
        h.dropbox.reply(ok(pageJson("c", false, folderJson("id:1", "Books", "/Books"))))
        val listing = assertIs<DropboxFolders.Loaded>(h.picker().list(SERVER, ""))
        assertEquals(listOf("Books"), listing.folders.map { it.name })
    }

    @Test
    fun `a revoked sign-in in the picker is Reconnect and marks the server`() = runTest {
        val h = Harness()
        h.dropbox.tokenRevoked = true
        assertIs<DropboxFolders.Reconnect>(h.picker().list(SERVER, ""))
        assertTrue(h.state().needsReconnect)
    }

    @Test
    fun `no connection in the picker is Failed and marks nothing`() = runTest {
        val h = Harness()
        h.dropbox.networkDown = true
        assertIs<DropboxFolders.Failed>(h.picker().list(SERVER, ""))
        assertFalse(h.state().needsReconnect)
    }

    @Test
    fun `a server with no usable sign-in is Reconnect`() = runTest {
        val h = Harness()
        assertIs<DropboxFolders.Reconnect>(DropboxPickerSource({ null }, h.states).list(SERVER, ""))
    }

    private fun TestScopeSync(h: Harness, scope: kotlinx.coroutines.CoroutineScope) =
        DropboxSync(scope, { h.library }, h.states, { h.present().size }, tickMs = 50)

    @Test
    fun `choosing a folder scans it and keeps its name and ends Idle`() = runTest {
        val h = Harness()
        h.dropbox.reply(ok(pageJson("c", false, fileJson("id:1", "a.epub", "/books/a.epub"))))
        val sync = TestScopeSync(h, backgroundScope)
        sync.choose(SERVER, "/books", "Books").join()
        assertEquals(listOf("a"), h.titles())
        val status = sync.status(SERVER)
        assertEquals("Books", status.folderName)
        assertEquals(1, status.bookCount)
        assertEquals(DropboxPhase.Idle, status.phase)
    }

    @Test
    fun `a scan that cannot reach Dropbox is Paused and the shelf stays`() = runTest {
        val h = Harness()
        h.dropbox.reply(ok(pageJson("c", false, fileJson("id:1", "a.epub", "/books/a.epub"))))
        val sync = TestScopeSync(h, backgroundScope)
        sync.choose(SERVER, "/books", "Books").join()
        h.dropbox.networkDown = true
        sync.refresh(SERVER).join()
        assertEquals(DropboxPhase.Paused, sync.status(SERVER).phase)
        assertEquals(listOf("a"), h.titles())
    }

    @Test
    fun `a revoked sign-in during a scan is Reconnect and the flag survives a restart`() = runTest {
        val h = Harness()
        val sync = TestScopeSync(h, backgroundScope)
        sync.choose(SERVER, "/books", "Books").join()
        h.clock += 5 * 3_600_000L // the access token has expired, so a refresh is asked for
        h.dropbox.tokenRevoked = true
        sync.refresh(SERVER).join()
        assertEquals(DropboxPhase.Reconnect, sync.status(SERVER).phase)
        assertEquals(DropboxPhase.Reconnect, TestScopeSync(h, backgroundScope).status(SERVER).phase)
    }

    @Test
    fun `a folder that is gone is FolderGone`() = runTest {
        val h = Harness()
        h.dropbox.reply(failure(409, """{"error_summary":"path/not_found/..","error":{".tag":"path"}}"""))
        val sync = TestScopeSync(h, backgroundScope)
        sync.choose(SERVER, "/books", "Books").join()
        assertEquals(DropboxPhase.FolderGone, sync.status(SERVER).phase)
    }

    @Test
    fun `refused by the team is TeamLimit`() = runTest {
        val h = Harness()
        h.dropbox.reply(failure(403))
        val sync = TestScopeSync(h, backgroundScope)
        sync.choose(SERVER, "/books", "Books").join()
        assertEquals(DropboxPhase.TeamLimit, sync.status(SERVER).phase)
    }

    @Test
    fun `stop during a running scan leaves nothing to re-add after the clear`() = runTest {
        val gate = CompletableDeferred<Unit>()
        val entered = CompletableDeferred<Unit>()
        val client = HttpClient(
            MockEngine { request: HttpRequestData ->
                if (request.url.encodedPath == "/oauth2/token") {
                    respond("""{"access_token":"AT","token_type":"bearer","expires_in":14400}""", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
                } else {
                    entered.complete(Unit)
                    gate.await()
                    respond(pageJson("c", false, fileJson("id:1", "a.epub", "/books/a.epub")), HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
                }
            },
        ) { expectSuccess = false }
        val h = Harness()
        val config = DropboxConfiguration(TEST_KEY)
        val api = DropboxApi(config, DropboxTokens(DropboxOAuth(config, client), "RT-1") { h.clock }, client) { }
        val library = DropboxLibrary(SERVER, ACCOUNT, api, h.files, h.cache, h.states) { h.clock }
        val sync = DropboxSync(backgroundScope, { library }, h.states, { h.present().size }, tickMs = 50)
        h.states.update(SERVER) { it.copy(folderPath = "/books") }
        // a scan the repository started, which the runner does not own
        val scan = launch { library.sync(force = true) }
        entered.await()
        val stopping = launch { sync.stop(SERVER) }
        gate.complete(Unit)
        stopping.join()
        scan.join()
        h.files.clearDataForServer(SERVER)
        h.cache.clear(SERVER)
        h.states.clear(SERVER)
        advanceUntilIdle()
        assertEquals(emptyList(), h.files.getAll(SERVER))
        assertTrue(h.cache.all(SERVER).isEmpty())
        assertNull(h.state().folderPath)
    }
}

package com.retro99.server.dropbox

import com.retro99.database.api.dropbox.DropboxFileState
import io.ktor.http.HttpMethod
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class DropboxSourceGuardsTest {

    @Test
    fun `no write route is ever called`() = runTest {
        val h = Harness()
        h.dropbox.reply(ok(pageJson("c1", false, fileJson("id:A1", "Alpha Secret.epub", "/books/Alpha Secret.epub"))))
        h.library.changeFolder("/books")
        h.clock += 16 * 60_000
        h.dropbox.reply(ok(pageJson("c2", false, deletedJson("/books/Alpha Secret.epub"))))
        h.library.sync()
        h.dropbox.reply(failure(409, """{"error":{".tag":"reset"}}"""), ok(pageJson("c3", false)))
        h.library.sync(force = true)
        h.dropbox.reply(ok(pageJson("n1", false)))
        h.library.changeFolder("/other")
        val allowed = setOf("/2/files/list_folder", "/2/files/list_folder/continue", "/2/files/download", "/oauth2/token", "/2/auth/token/revoke")
        h.dropbox.fake.requests.forEach { request ->
            assertTrue(request.route in allowed, request.route)
            assertEquals(HttpMethod.Post, request.method)
        }
        assertTrue(h.dropbox.routes.isNotEmpty())
    }

    @Test
    fun `revoked access marks needs reconnect and keeps rows and shelf`() = runTest {
        val h = Harness()
        h.dropbox.reply(ok(pageJson("c1", false, fileJson("id:A1", "Alpha.epub", "/books/Alpha.epub"))))
        h.library.changeFolder("/books")
        h.clock += 5 * 60 * 60_000 // the access token has run out
        h.dropbox.tokenRevoked = true
        assertEquals(DropboxSyncResult.NeedsReconnect, h.library.sync())
        assertTrue(h.state().needsReconnect)
        assertEquals(listOf("Alpha"), h.titles())
        assertEquals(DropboxFileState.Present, h.files.rows.getValue(uuidOf("id:A1")).state)
        assertEquals("c1", h.state().cursor)
    }

    @Test
    fun `a 401 after a fresh token also needs a reconnect`() = runTest {
        val h = Harness()
        h.dropbox.reply(ok(pageJson("c1", false, fileJson("id:A1", "Alpha.epub", "/books/Alpha.epub"))))
        h.library.changeFolder("/books")
        h.clock += 16 * 60_000
        h.dropbox.reply(failure(401), failure(401))
        assertEquals(DropboxSyncResult.NeedsReconnect, h.library.sync())
        assertTrue(h.state().needsReconnect)
        assertEquals(listOf("Alpha"), h.titles())
    }

    @Test
    fun `while needs reconnect is set nothing is asked even when forced`() = runTest {
        val h = Harness()
        h.dropbox.reply(ok(pageJson("c1", false, fileJson("id:A1", "Alpha.epub", "/books/Alpha.epub"))))
        h.library.changeFolder("/books")
        h.states.update(SERVER) { it.copy(needsReconnect = true) }
        val before = h.dropbox.fake.requests.size
        assertEquals(DropboxSyncResult.NeedsReconnect, h.library.sync(force = true))
        assertEquals(DropboxSyncResult.NeedsReconnect, h.library.changeFolder("/elsewhere"))
        assertEquals(before, h.dropbox.fake.requests.size)
        assertEquals(listOf("Alpha"), h.titles())
    }

    @Test
    fun `a failed scan names no file and no id`() = runTest {
        val h = Harness()
        h.dropbox.reply(failure(500, """{"error_summary":"path/not_found/Alpha Secret.epub id:A1"}"""))
        val result = assertIs<DropboxSyncResult.Failed>(h.library.changeFolder("/Private Folder"))
        assertClean(result.error)
        assertClean(result)
    }

    @Test
    fun `a network error that holds the address leaks nothing`() = runTest {
        val h = Harness()
        h.dropbox.networkDown = true
        val result = assertIs<DropboxSyncResult.Failed>(h.library.changeFolder("/Private Folder"))
        assertIs<DropboxException.Network>(result.error)
        assertClean(result.error)
        assertFalse(result.error.cause?.message.orEmpty().contains("Private"))
    }

    @Test
    fun `a rate limit that runs out carries no names either`() = runTest {
        val h = Harness()
        repeat(5) { h.dropbox.reply(Reply(429, """{"error":{"reason":{".tag":"too_many_requests"},"retry_after":1}}""")) }
        val result = assertIs<DropboxSyncResult.Failed>(h.library.changeFolder("/Private Folder"))
        assertClean(result.error)
    }

    private fun assertClean(value: Any) {
        val text = value.toString() + ((value as? Throwable)?.message.orEmpty())
        listOf("Alpha", "A1", "Private", "/books", "id:").forEach { secret ->
            assertFalse(text.contains(secret), "$secret in $text")
        }
    }
}

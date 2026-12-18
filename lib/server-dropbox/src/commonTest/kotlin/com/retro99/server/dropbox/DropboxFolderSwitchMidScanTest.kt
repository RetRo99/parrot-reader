package com.retro99.server.dropbox

import com.retro99.server.api.ServerConfig
import com.retro99.server.api.ServerType
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** QA-BUG-1957: a scan of one folder must not save its cursor once another folder (or none) is chosen. */
class DropboxFolderSwitchMidScanTest {
    private val server = ServerConfig(SERVER, "Dropbox", ServerType.Dropbox, "https://content.dropboxapi.com", 0, instanceIds = listOf("dbid:1"))

    private fun pulled(path: String) = JsonObject(mapOf("folderPath" to JsonPrimitive(path), "folderName" to JsonPrimitive(path)))

    private suspend fun Harness.settledOn(path: String) {
        dropbox.reply(ok(pageJson("c-first", false)))
        library.changeFolder(path)
    }

    /** Runs a scan of /b while [during] happens after its listing and before its save. */
    private suspend fun Harness.scanBWhile(during: suspend () -> Unit) {
        settledOn("/a")
        dropbox.reply(ok(pageJson("c-old", false)))
        var once = true
        files.onGetAll = { if (once) { once = false; during() } }
        library.changeFolder("/b")
        files.onGetAll = null
    }

    private suspend fun Harness.nextScanListsFromScratch(path: String) {
        dropbox.reply(ok(pageJson("c-new", false)))
        val before = dropbox.routes.size
        library.sync(force = true)
        assertEquals("/2/files/list_folder", dropbox.routes[before])
        assertTrue(dropbox.body(before).contains(""""path":"$path""""), dropbox.body(before))
        assertEquals("c-new", state().cursor)
    }

    @Test
    fun `an old folder's cursor is not saved after another folder was picked`() = runTest {
        val h = Harness()
        val extras = DropboxSourceExtras(h.states)
        h.scanBWhile { extras.adopted(server, pulled("/c"), signedIn = true) }
        val s = h.state()
        assertEquals("/c", s.folderPath)
        assertNull(s.cursor)
        assertTrue(s.rescan)
        h.nextScanListsFromScratch("/c")
    }

    @Test
    fun `the folder changed back still drops the scan that began before the change`() = runTest {
        val h = Harness()
        val extras = DropboxSourceExtras(h.states)
        h.scanBWhile {
            extras.adopted(server, pulled("/c"), signedIn = true)
            extras.adopted(server, pulled("/b"), signedIn = true)
        }
        val s = h.state()
        assertEquals("/b", s.folderPath)
        assertNull(s.cursor)
        assertTrue(s.rescan)
        h.nextScanListsFromScratch("/b")
    }

    @Test
    fun `a source removed mid scan gets no state back`() = runTest {
        val h = Harness()
        h.scanBWhile { h.states.clear(SERVER) }
        val s = h.state()
        assertNull(s.folderPath)
        assertNull(s.cursor)
        assertEquals(false, s.firstScanDone)
    }

    @Test
    fun `a stale scan writes no rows and removes none`() = runTest {
        val h = Harness()
        val extras = DropboxSourceExtras(h.states)
        h.dropbox.reply(ok(pageJson("c1", false, fileJson("id:A1", "Alpha.epub", "/a/Alpha.epub"))))
        h.library.changeFolder("/a")
        // the scan of /b lists only a new book, so a live scan would add it and mark Alpha gone
        h.dropbox.reply(ok(pageJson("c-old", false, fileJson("id:B1", "Beta.epub", "/b/Beta.epub"))))
        var once = true
        h.files.onGetAll = { if (once) { once = false; extras.adopted(server, pulled("/c"), signedIn = true) } }
        h.library.changeFolder("/b")
        h.files.onGetAll = null
        assertEquals(listOf("Alpha"), h.titles())
        assertEquals(listOf("Alpha"), h.present().map { it.name.removeSuffix(".epub") })
        assertEquals(1, h.files.rows.size)
    }

    @Test
    fun `a source removed and added again cannot revive a stale scan by epoch`() = runTest {
        val h = Harness()
        val extras = DropboxSourceExtras(h.states)
        h.scanBWhile {
            h.states.clear(SERVER)
            extras.adopted(server, pulled("/x"), signedIn = true)
            extras.adopted(server, pulled("/b"), signedIn = true)
        }
        val s = h.state()
        assertEquals("/b", s.folderPath)
        assertNull(s.cursor)
        assertTrue(s.rescan)
    }

    @Test
    fun `a reset cursor scan of an old folder saves nothing after a folder switch`() = runTest {
        val h = Harness()
        val extras = DropboxSourceExtras(h.states)
        h.settledOn("/b")
        h.dropbox.reply(
            failure(409, """{"error_summary":"reset/..","error":{".tag":"reset"}}"""),
            ok(pageJson("c-old", false)),
        )
        var calls = 0 // the damage check reads once, the reset scan then applies
        h.files.onGetAll = { if (++calls == 2) { extras.adopted(server, pulled("/c"), signedIn = true) } }
        h.library.sync(force = true)
        h.files.onGetAll = null
        val s = h.state()
        assertEquals("/c", s.folderPath)
        assertNull(s.cursor)
        assertTrue(s.rescan)
        h.nextScanListsFromScratch("/c")
    }

    @Test
    fun `one server's held scan write does not stall another server's state`() = runTest {
        val h = Harness()
        val held = CompletableDeferred<Unit>()
        val entered = CompletableDeferred<Unit>()
        h.dropbox.reply(ok(pageJson("c1", false, fileJson("id:A1", "Alpha.epub", "/a/Alpha.epub"))))
        h.cache.onSave = { entered.complete(Unit); held.await() }
        val scan = launch { h.library.changeFolder("/a") }
        entered.await()
        withTimeout(1_000) {
            h.states.update("other") { it.copy(folderPath = "/z") }
            assertEquals("/z", h.states.get("other").folderPath)
            assertEquals(listOf("other"), h.states.serverIds().filter { it == "other" })
        }
        held.complete(Unit)
        scan.join()
    }

    @Test
    fun `an update racing clearAll leaves no state without an index entry`() = runTest {
        val h = Harness()
        val held = CompletableDeferred<Unit>()
        val entered = CompletableDeferred<Unit>()
        h.states.update("s1") { it.copy(folderPath = "/a") }
        // s1's lock is held, so clearAll waits on it while a first update of s2 goes through
        val holder = launch { h.states.updateIf("s1") { entered.complete(Unit); held.await(); it } }
        entered.await()
        val clearing = launch { h.states.clearAll() }
        testScheduler.runCurrent()
        h.states.update("s2") { it.copy(folderPath = "/z") }
        held.complete(Unit)
        holder.join()
        clearing.join()
        assertNull(h.states.get("s1").folderPath)
        val ids = h.states.serverIds()
        assertEquals("/z" == h.states.get("s2").folderPath, "s2" in ids, "state and index entry agree")
    }

    @Test
    fun `a reconnect flag is not written for a source removed mid scan`() = runTest {
        val h = Harness()
        h.settledOn("/b")
        h.clock += 16 * 60_000
        h.dropbox.reply(failure(401), failure(401))
        var calls = 0
        h.cache.onAll = { if (++calls == 2) h.states.clear(SERVER) }
        assertEquals(DropboxSyncResult.NeedsReconnect, h.library.sync())
        h.cache.onAll = null
        assertFalse(h.state().needsReconnect)
        assertFalse(SERVER in h.states.serverIds())
    }

    @Test
    fun `a reconnect flag is still written when another folder was picked mid scan`() = runTest {
        val h = Harness()
        val extras = DropboxSourceExtras(h.states)
        h.settledOn("/b")
        h.clock += 16 * 60_000
        h.dropbox.reply(failure(401), failure(401))
        var calls = 0
        h.cache.onAll = { if (++calls == 2) extras.adopted(server, pulled("/c"), signedIn = true) }
        assertEquals(DropboxSyncResult.NeedsReconnect, h.library.sync())
        h.cache.onAll = null
        assertTrue(h.state().needsReconnect)
        assertEquals("/c", h.state().folderPath)
    }
}

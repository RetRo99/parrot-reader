package com.retro99.server.dropbox

import com.retro99.preferences.api.Preferences
import com.retro99.preferences.api.PreferencesKey
import com.retro99.preferences.testing.InMemoryPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** QA-BUG-2091, 2093, 2095, 2096: steps that belong together, and a dropped scan that said Synced. */
class DropboxAtomicityTest {
    @Test
    fun `a failed row write leaves no book in the cache`() = runTest {
        val h = Harness()
        h.dropbox.reply(ok(pageJson("c1", false, fileJson("id:A1", "Alpha.epub", "/a/Alpha.epub"))))
        h.files.failApply = true
        val result = h.library.changeFolder("/a")
        assertTrue(result is DropboxSyncResult.Failed, result.toString())
        assertEquals(emptyList(), h.titles())
    }

    @Test
    fun `a failed cache write leaves rows that the next sync repairs`() = runTest {
        val h = Harness()
        h.dropbox.reply(ok(pageJson("c1", false, fileJson("id:A1", "Alpha.epub", "/a/Alpha.epub"))))
        h.cache.failSave = true
        h.library.changeFolder("/a")
        h.cache.failSave = false
        h.dropbox.reply(ok(pageJson("c2", false, fileJson("id:A1", "Alpha.epub", "/a/Alpha.epub"))))
        h.library.sync()
        assertEquals(listOf("Alpha"), h.titles())
    }

    @Test
    fun `choosing a folder keeps the old name when the change is refused`() = runTest {
        val h = Harness()
        h.dropbox.reply(ok(pageJson("c1", false)))
        h.library.changeFolder("/a")
        h.states.update(SERVER) { it.copy(folderName = "A", needsReconnect = true) }
        val sync = DropboxSync(backgroundScope, { h.library }, h.states, { 0 })
        sync.choose(SERVER, "/b", "B").join()
        assertEquals("A", h.state().folderName)
        assertEquals("/a", h.state().folderPath)
    }

    @Test
    fun `choosing a folder sets the name with the path`() = runTest {
        val h = Harness()
        h.dropbox.reply(ok(pageJson("c1", false)))
        val sync = DropboxSync(backgroundScope, { h.library }, h.states, { 0 })
        sync.choose(SERVER, "/b", "B").join()
        assertEquals("B", h.state().folderName)
        assertEquals("/b", h.state().folderPath)
    }

    @Test
    fun `clearAll also clears a server first saved while it was clearing`() = runTest {
        val inner = InMemoryPreferences()
        lateinit var store: DropboxStateStore
        var once = true
        val prefs = object : Preferences by inner {
            override fun remove(key: PreferencesKey) {
                inner.remove(key)
                // Another server's first state lands after the ids were read.
                if (once) { once = false; launch(Dispatchers.Unconfined) { store.update("late") { it.copy(folderPath = "/z") } } }
            }
        }
        store = DropboxStateStore(prefs) { "user" }
        store.update("early") { it.copy(folderPath = "/a") }
        store.clearAll()
        assertEquals(emptyList(), store.serverIds())
        assertEquals(null, store.get("late").folderPath)
    }

    @Test
    fun `a scan whose folder was changed mid scan does not report Synced`() = runTest {
        val h = Harness()
        val extras = DropboxSourceExtras(h.states)
        h.dropbox.reply(ok(pageJson("c-first", false)))
        h.library.changeFolder("/a")
        h.dropbox.reply(ok(pageJson("c-old", false)))
        var once = true
        h.files.onGetAll = {
            if (once) {
                once = false
                extras.adopted(
                    com.retro99.server.api.ServerConfig(SERVER, "Dropbox", com.retro99.server.api.ServerType.Dropbox, "https://content.dropboxapi.com", 0, instanceIds = listOf("dbid:1")),
                    kotlinx.serialization.json.JsonObject(mapOf("folderPath" to kotlinx.serialization.json.JsonPrimitive("/c"), "folderName" to kotlinx.serialization.json.JsonPrimitive("/c"))),
                    signedIn = true,
                )
            }
        }
        val result = h.library.changeFolder("/b")
        h.files.onGetAll = null
        assertEquals(DropboxSyncResult.Superseded, result)
    }

    private suspend fun Harness.scanned(vararg files: String) {
        dropbox.reply(ok(pageJson("c1", false, *files)))
        library.changeFolder("/a")
    }

    @Test
    fun `a failed removal leaves nothing the next sync does not repair`() = runTest {
        val h = Harness()
        h.scanned(fileJson("id:A1", "Alpha.epub", "/a/Alpha.epub"))
        h.dropbox.reply(ok(pageJson("c2", false, deletedJson("/a/Alpha.epub"))))
        h.cache.failRemove = true
        assertTrue(runCatching { h.library.sync(force = true) }.isFailure)
        h.cache.failRemove = false
        h.dropbox.reply(ok(pageJson("c3", false)))
        h.library.sync(force = true)
        assertEquals(emptyList(), h.titles())
    }

    @Test
    fun `a cancelled row write still takes back the books it added`() = runTest {
        val h = Harness()
        h.dropbox.reply(ok(pageJson("c1", false, fileJson("id:A1", "Alpha.epub", "/a/Alpha.epub"))))
        h.cache.onRemove = { yield() }
        lateinit var job: kotlinx.coroutines.Job
        h.files.onApply = { job.cancel(); yield() }
        job = launch { h.library.changeFolder("/a") }
        job.join()
        assertEquals(emptyList(), h.titles())
    }

    @Test
    fun `a failed row write puts a changed book back as it was`() = runTest {
        val h = Harness()
        h.scanned(fileJson("id:A1", "Alpha.epub", "/a/Alpha.epub"))
        h.clock += 16 * 60_000
        h.dropbox.reply(ok(pageJson("c2", false, fileJson("id:A1", "Beta.epub", "/a/Beta.epub"))))
        h.files.failApply = true
        assertTrue(h.library.sync(force = true) is DropboxSyncResult.Failed)
        assertEquals(listOf("Alpha"), h.titles())
    }

    @Test
    fun `a failing rollback keeps the original error`() = runTest {
        val h = Harness()
        h.dropbox.reply(ok(pageJson("c1", false, fileJson("id:A1", "Alpha.epub", "/a/Alpha.epub"))))
        h.files.failApply = true
        h.cache.failRemove = true
        val result = h.library.changeFolder("/a")
        assertTrue(result is DropboxSyncResult.Failed, result.toString())
    }

    @Test
    fun `clearAll clears only the profile it started on when the profile changes`() = runTest {
        val inner = InMemoryPreferences()
        var user = "one"
        lateinit var store: DropboxStateStore
        val prefs = object : Preferences by inner {
            override fun remove(key: PreferencesKey) {
                inner.remove(key)
                // The profile changes while the first profile is being cleared; the new one has its own state.
                if (user == "one") { user = "two"; launch(Dispatchers.Unconfined) { store.update("srv2") { it.copy(folderPath = "/two") } } }
            }
        }
        store = DropboxStateStore(prefs) { user }
        store.update("srv1") { it.copy(folderPath = "/one") }
        store.clearAll()
        assertEquals("/two", store.get("srv2").folderPath)
        assertEquals(listOf("srv2"), store.serverIds())
    }
}

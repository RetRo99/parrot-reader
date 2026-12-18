package com.retro99.server.dropbox

import com.retro99.database.api.dropbox.DropboxFileEntity
import com.retro99.database.api.dropbox.DropboxFilesDatabase
import com.retro99.preferences.api.PreferencesKey
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DropboxStateAndClearTest {

    private suspend fun Harness.scan() {
        dropbox.reply(ok(pageJson("c1", false, fileJson("id:A1", "Alpha.epub", "/books/Alpha.epub"))))
        library.changeFolder("/books")
    }

    @Test
    fun `state survives a new store over the same preferences`() = runTest {
        val h = Harness()
        h.scan()
        val again = DropboxStateStore(h.preferences) { "user" }
        assertEquals("/books", again.get(SERVER).folderPath)
        assertEquals("c1", again.get(SERVER).cursor)
        assertEquals(DropboxServerState(), DropboxStateStore(h.preferences) { "someone else" }.get(SERVER))
    }

    @Test
    fun `clearing one server removes its rows cache and state only`() = runTest {
        val h = Harness()
        h.scan()
        h.states.update("other") { it.copy(folderPath = "/x") }
        h.cache.books["keep"] = h.cache.books.values.first().copy(uuid = "keep", serverId = "other")
        val clearer = h.clearer()
        clearer.clearDataForServer("not-dropbox")
        assertEquals(1, h.files.rows.size)
        clearer.clearDataForServer(SERVER)
        assertEquals(emptyList(), h.files.getAll(SERVER))
        assertEquals(listOf("keep"), h.cache.books.keys.toList())
        assertNull(h.states.get(SERVER).folderPath)
        assertEquals("/x", h.states.get("other").folderPath)
    }

    @Test
    fun `clearing the last server leaves no Dropbox state in preferences`() = runTest {
        val h = Harness()
        h.scan()
        h.clearer().clearDataForServer(SERVER)
        assertNull(h.preferences.getStringOrNull(PreferencesKey.UserScoped("user", "DropboxStateServers")))
        assertNull(h.preferences.getStringOrNull(PreferencesKey.UserScoped("user", "DropboxState_$SERVER")))
        assertEquals(emptyList(), h.states.serverIds())
    }

    @Test
    fun `clearing one of two servers keeps the other in the index`() = runTest {
        val h = Harness()
        h.scan()
        h.states.update("other") { it.copy(folderPath = "/x") }
        h.clearer().clearDataForServer(SERVER)
        assertEquals(listOf("other"), h.states.serverIds())
    }

    @Test
    fun `signing out of everything clears every Dropbox server`() = runTest {
        val h = Harness()
        h.scan()
        h.states.update("other") { it.copy(folderPath = "/x") }
        h.clearer().clearAllData()
        assertTrue(h.files.rows.isEmpty())
        assertTrue(h.cache.books.isEmpty())
        assertNull(h.states.get(SERVER).folderPath)
        assertNull(h.states.get("other").folderPath)
    }

    @Test
    fun `signing out of a Storyteller server leaves its books and downloads alone`() = runTest {
        // QA-BUG-0187: sign-out runs every clearer for every server; the shared books cache holds other servers' books too.
        val h = Harness()
        h.scan()
        val book = h.cache.books.values.first().copy(uuid = "pride", serverId = "storyteller-1", serverType = com.retro99.server.api.ServerType.Storyteller)
        h.cache.books["pride"] = book
        h.device.copies["pride"] = "/files/ebooks/pride_ebook.epub"

        h.clearer().clearDataForServer("storyteller-1")

        assertTrue(h.device.removed.isEmpty(), "removed ${h.device.removed}")
        assertEquals(mapOf("pride" to "/files/ebooks/pride_ebook.epub"), h.device.copies.filterKeys { it == "pride" })
        assertEquals(book, h.cache.books["pride"])
    }

    @Test
    fun `disconnecting removes the files and audio of that server's books and nothing else`() = runTest {
        val h = Harness()
        h.scan()
        val mine = h.cache.books.keys.toList()
        // A book kept on the shelf after the folder changed has a copy too.
        h.cache.books["moved"] = h.cache.books.getValue(mine.first()).copy(uuid = "moved")
        h.cache.books["theirs"] = h.cache.books.getValue(mine.first()).copy(uuid = "theirs", serverId = "other")
        h.device.copies.putAll(mapOf(mine.first() to "/f/a", "moved" to "/f/m", "theirs" to "/f/t", "local" to "/f/l"))
        h.clearer().clearDataForServer(SERVER)
        assertEquals(setOf(mine.first(), "moved") + mine, h.device.removed.toSet())
        assertEquals(mapOf("theirs" to "/f/t", "local" to "/f/l"), h.device.copies)
        assertTrue(h.device.forgotten.isEmpty(), "the reading place stays")
    }

    @Test
    fun `signing out of everything removes the files of every Dropbox server`() = runTest {
        val h = Harness()
        h.scan()
        val id = h.cache.books.keys.single()
        h.device.copies[id] = "/f/a"
        h.clearer().clearAllData()
        assertEquals(listOf(id), h.device.removed)
    }

    @Test
    fun `disconnecting still completes when reading the file rows fails`() = runTest {
        val h = Harness()
        h.scan()
        val id = h.cache.books.keys.single()
        h.device.copies[id] = "/f/a"
        val broken = object : DropboxFilesDatabase by h.files {
            override suspend fun getAll(serverId: String): List<DropboxFileEntity> = error("read failed")
        }
        h.clearer(broken).clearDataForServer(SERVER)
        assertEquals(listOf(id), h.device.removed, "the shelf's books are still cleaned")
        assertTrue(h.cache.books.isEmpty())
        assertNull(h.states.get(SERVER).folderPath)
    }
}

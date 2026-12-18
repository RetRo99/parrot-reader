package com.retro99.dropbox.ui

import com.retro99.server.dropbox.DropboxPhase
import com.retro99.server.dropbox.DropboxStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The strip says one thing: the worst state of any server, and nothing when all is well. */
class DropboxStripTest {
    private fun server(id: String, phase: DropboxPhase, folder: String? = "/Books", books: Int = 3, lastSync: Long = 5L) =
        DropboxShelfServer(id, DropboxStatus("Books", folder, books, lastSync, phase))

    @Test fun `all well shows no strip`() {
        assertNull(dropboxStripServer(listOf(server("a", DropboxPhase.Idle))))
    }

    @Test fun `the order is Reconnect then folder gone then no folder then Slow then Paused then Scanning then none found`() {
        val reconnect = server("reconnect", DropboxPhase.Reconnect)
        val gone = server("gone", DropboxPhase.FolderGone)
        val noFolder = server("noFolder", DropboxPhase.Idle, folder = null)
        val slow = server("slow", DropboxPhase.Slow)
        val paused = server("paused", DropboxPhase.Paused)
        val scanning = server("scanning", DropboxPhase.Scanning(0))
        val none = server("none", DropboxPhase.Idle, books = 0)
        val all = listOf(none, scanning, paused, slow, noFolder, gone, reconnect)
        for (shown in all.indices) {
            assertEquals(all.reversed()[shown].serverId, dropboxStripServer(all.reversed().drop(shown))?.serverId)
        }
    }

    @Test fun `a folder not scanned yet is not an empty folder`() {
        assertNull(dropboxStripServer(listOf(server("a", DropboxPhase.Idle, books = 0, lastSync = 0L))))
    }

    @Test fun `only Reconnect and folder gone are faults in error colours`() {
        assertEquals(true, dropboxStripIsFault(server("a", DropboxPhase.Reconnect).status))
        assertEquals(true, dropboxStripIsFault(server("a", DropboxPhase.FolderGone).status))
        assertEquals(false, dropboxStripIsFault(server("a", DropboxPhase.Idle, folder = null).status))
        assertEquals(false, dropboxStripIsFault(server("a", DropboxPhase.Slow).status))
    }
}

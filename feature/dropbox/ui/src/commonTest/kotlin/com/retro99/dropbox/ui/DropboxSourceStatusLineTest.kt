package com.retro99.dropbox.ui

import com.retro99.base.ui.compose.StatusBar
import com.retro99.base.ui.compose.StatusKind
import com.retro99.server.dropbox.DropboxPhase
import com.retro99.server.dropbox.DropboxStatus
import kotlin.test.*

class DropboxSourceStatusLineTest {
    private fun status(phase: DropboxPhase = DropboxPhase.Idle, folder: String? = "/books", needsWrite: Boolean = false) =
        DropboxStatus(null, folder, 1, 1, phase, needsWrite = needsWrite)

    @Test fun `connected Dropbox has no repair`() {
        assertEquals(StatusKind.Done, dropboxSourceStatusLine(status()).kind)
        assertNull(dropboxSourceStatusLine(status()).fix)
    }
    @Test fun `Dropbox scan has a progress bar`() {
        val line = dropboxSourceStatusLine(status(DropboxPhase.Scanning(2)))
        assertEquals(StatusKind.Working, line.kind)
        assertEquals(StatusBar.Running, line.bar)
        assertNull(line.fix)
    }
    @Test fun `Dropbox problems and missing folder open management`() {
        for (phase in listOf(DropboxPhase.Reconnect, DropboxPhase.FolderGone, DropboxPhase.TeamLimit)) {
            val line = dropboxSourceStatusLine(status(phase))
            assertEquals(StatusKind.Problem, line.kind)
            assertNotNull(line.fix)
        }
        assertNotNull(dropboxSourceStatusLine(status(folder = null)).fix)
        assertNotNull(dropboxSourceStatusLine(status(needsWrite = true)).fix)
        assertNotNull(dropboxSourceStatusLine(status(DropboxPhase.Paused)).fix)
        assertNotNull(dropboxSourceStatusLine(status(DropboxPhase.Slow)).fix)
    }
}

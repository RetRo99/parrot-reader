package com.retro99.books.ui.detail

import com.retro99.books.domain.DropboxAudioToGet
import com.retro99.books.domain.DropboxPreparedAudioAvailability
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** Run 5, place D: the book page's "prepared audio is in your Dropbox" line. */
class DropboxAudioOnPageTest {
    private class Port(var has: DropboxAudioToGet? = DropboxAudioToGet(), var fail: Boolean = false) : DropboxPreparedAudioAvailability {
        val downloaded = mutableListOf<Pair<String, String?>>()
        val asked = mutableListOf<Pair<String, String?>>()
        override suspend fun audioToGet(bookId: String, serverId: String?): DropboxAudioToGet? { asked += bookId to serverId; if (fail) error("boom"); return has }
        override suspend fun downloadAudio(bookId: String, serverId: String?) { downloaded += bookId to serverId; has = null }
    }

    @Test fun `without Dropbox on this device the line is not shown`() = runTest {
        assertNull(DropboxAudioOnPage(null).available("b", "s"))
    }

    @Test fun `the line shows when Dropbox has audio for the book`() = runTest {
        assertNotNull(DropboxAudioOnPage(Port(has = DropboxAudioToGet())).available("b", "s"))
        assertNull(DropboxAudioOnPage(Port(has = null)).available("b", "s"))
    }

    @Test fun `another voice is passed on so the line can name it`() = runTest {
        val other = DropboxAudioToGet("Nova", 3)
        assertEquals(other, DropboxAudioOnPage(Port(has = other)).available("b", "s"))
    }

    @Test fun `the books own server id goes to the port for the lookup and the download`() = runTest {
        val port = Port()
        DropboxAudioOnPage(port).available("b", "srv")
        DropboxAudioOnPage(port).download("b", "srv", DropboxAudioToGet())
        assertEquals(listOf<Pair<String, String?>>("b" to "srv", "b" to "srv"), port.asked)
        assertEquals(listOf<Pair<String, String?>>("b" to "srv"), port.downloaded)
    }

    @Test fun `a failing lookup hides the line instead of breaking the page`() = runTest {
        assertNull(DropboxAudioOnPage(Port(fail = true)).available("b", "s"))
    }

    @Test fun `the button downloads the book and then asks again`() = runTest {
        val port = Port()
        assertNull(DropboxAudioOnPage(port).download("b", "s", DropboxAudioToGet()))
        assertEquals(listOf<Pair<String, String?>>("b" to "s"), port.downloaded)
    }

    @Test fun `a download that fails keeps the line and does not throw`() = runTest {
        val shown = DropboxAudioToGet("Nova", 2)
        val port = object : DropboxPreparedAudioAvailability {
            override suspend fun audioToGet(bookId: String, serverId: String?) = shown
            override suspend fun downloadAudio(bookId: String, serverId: String?) = error("offline")
        }
        assertEquals(shown, DropboxAudioOnPage(port).download("b", "s", shown))
    }
}

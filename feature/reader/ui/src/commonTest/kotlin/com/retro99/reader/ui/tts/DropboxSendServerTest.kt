package com.retro99.reader.ui.tts

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DropboxSendServerTest {
    @Test fun `the first server that needs no reconnect is the one a send uses`() = runTest {
        assertEquals("two", pickSendServer(listOf("one", "two", "three")) { it == "one" })
    }

    @Test fun `when every server needs a reconnect the first is still reported`() = runTest {
        assertEquals("one", pickSendServer(listOf("one", "two")) { true })
    }

    @Test fun `no server is none`() = runTest {
        assertNull(pickSendServer(emptyList<String>()) { false })
    }

    @Test fun `the account is the first instance id`() {
        assertEquals("dbid:a", sendAccountOf("srv", listOf("dbid:a", "dbid:b")) { error("no log expected") })
    }

    @Test fun `a server with no instance id falls back to its own id and logs`() {
        val logs = mutableListOf<String>()
        assertEquals("srv", sendAccountOf("srv", emptyList()) { logs += it })
        assertEquals("srv", sendAccountOf("srv", listOf(" ")) { logs += it })
        assertTrue(logs.size == 2, "$logs")
    }

    @Test fun `a send keeps the server its access check chose even when that server now needs a reconnect`() = runTest {
        // Picking again per call would move the rest of the chapter to "two", another account.
        assertEquals("one", sinkServerId(pinned = "one", enabledIds = listOf("one", "two")) { "two" })
    }

    @Test fun `with no pinned server or a pinned server that is gone the sink picks`() = runTest {
        assertEquals("two", sinkServerId(pinned = null, enabledIds = listOf("one", "two")) { "two" })
        assertEquals("two", sinkServerId(pinned = "removed", enabledIds = listOf("two")) { "two" })
    }
}

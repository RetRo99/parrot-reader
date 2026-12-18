package com.retro99.settings.ui.servers

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** QA-BUG-1290: Back from a server page opened from Add books returns to Add books. */
class ServerDetailNavTest {
    @Test
    fun `Back from a page opened from Add books leaves the page`() {
        assertTrue(ServerDetailNav().openedFromOutside("s1").backLeavesPage)
    }

    @Test
    fun `Back from a page opened from the server list shows the list`() {
        assertFalse(ServerDetailNav().opened("s1").backLeavesPage)
    }

    @Test
    fun `Settings entry with no server open never leaves the page`() {
        assertFalse(ServerDetailNav().backLeavesPage)
    }

    @Test
    fun `a removed server falls back to the list and a later list page is the lists own`() {
        val gone = ServerDetailNav().openedFromOutside("s1").serverGone()
        assertNull(gone.serverId)
        assertFalse(gone.backLeavesPage)
        assertFalse(gone.opened("s2").backLeavesPage)
    }

    @Test
    fun `opening another server from the list after the Add books page is the lists own`() {
        val next = ServerDetailNav().openedFromOutside("s1").toList().opened("s2")
        assertEquals("s2", next.serverId)
        assertFalse(next.backLeavesPage)
    }
}

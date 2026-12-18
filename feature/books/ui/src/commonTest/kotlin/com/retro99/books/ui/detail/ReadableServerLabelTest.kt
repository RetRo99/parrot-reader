package com.retro99.books.ui.detail

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ReadableServerLabelTest {
    @Test
    fun `an internal local id is never shown as a server name`() {
        assertNull("local:abc123".readableServerLabel())
    }

    @Test
    fun `a real server name and a missing one pass through`() {
        assertEquals("Home server", "Home server".readableServerLabel())
        assertNull(null.readableServerLabel())
    }
}

package com.retro99.base

import com.retro99.base.server.ServerType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class BookEditKeyDropboxTest {
    @Test
    fun `a Dropbox book edit key stays on the device`() {
        val key = BookEditKey.of(ServerType.Dropbox, "server-1", "book-1")
        assertEquals("device:server-1:book-1", key)
        assertFalse(BookEditKey.syncs(key))
    }
}

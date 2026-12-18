package com.retro99.books.data

import com.retro99.base.BookEditKey
import com.retro99.server.api.ServerType
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/** QA-BUG-1214: an edit of a Dropbox book never gets a key that syncs, so its title never reaches Parrot Cloud. */
class DropboxEditKeyTest {
    private val dropboxBook = "0123456789abcdef0123456789abcdef"

    @Test
    fun `an edit of a Dropbox book is keyed to the device and does not sync`() = runTest {
        val key = FakeServerRegistry("dbx" to ServerType.Dropbox).editKey("dbx", dropboxBook)
        assertEquals("device:dbx:$dropboxBook", key)
        assertFalse(BookEditKey.syncs(key))
    }

    @Test
    fun `an edit of a book on an unknown server is keyed to the device too`() = runTest {
        val key = FakeServerRegistry().editKey("gone", dropboxBook)
        assertFalse(BookEditKey.syncs(key))
    }
}

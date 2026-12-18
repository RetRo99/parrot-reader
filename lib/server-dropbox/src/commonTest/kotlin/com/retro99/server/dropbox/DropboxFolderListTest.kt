package com.retro99.server.dropbox

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DropboxFolderListTest {
    @Test
    fun `the picker lists only the folders one level down over every page and sorted`() = runTest {
        val h = Harness()
        h.dropbox.reply(
            ok(pageJson("c1", true, folderJson("id:2", "Zebra", "/Zebra"), fileJson("id:f", "a.epub", "/a.epub"))),
            ok(pageJson("c2", false, folderJson("id:1", "apple", "/apple"))),
        )
        val folders = h.library.folders("")
        assertEquals(listOf("apple", "Zebra"), folders.map { it.name })
        assertEquals(listOf("/apple", "/zebra"), folders.map { it.path })
        assertTrue(h.dropbox.body(0).contains(""""recursive":false"""), h.dropbox.body(0))
        assertEquals(listOf("/2/files/list_folder", "/2/files/list_folder/continue"), h.dropbox.routes)
        // a listing for the picker changes nothing about the shelf
        assertEquals(null, h.state().folderPath)
        assertFalse(h.cache.books.isNotEmpty())
    }
}

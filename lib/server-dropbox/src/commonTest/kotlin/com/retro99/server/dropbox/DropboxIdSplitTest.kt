package com.retro99.server.dropbox

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

private const val FOLDER = "/books"

/**
 * Documented expectation (docs/dropbox-progress-sync-plan.md, "Cases"): a file deleted and uploaded
 * again gets a new Dropbox file id. A device that saw the delete keeps the old book id (same bytes);
 * a device that first meets the new file derives a new one. The two ids differ, so the place of that
 * one book stops syncing between them. Rare and accepted; a fix would need state shared by the devices.
 */
class DropboxIdSplitTest {
    @Test
    fun `after a delete and upload again two devices hold different ids for the book`() = runTest {
        val sawTheDelete = Harness()
        sawTheDelete.dropbox.reply(ok(pageJson("c1", false, fileJson("id:A1", "Alpha.epub", "/books/Alpha.epub", hash = "SAME", size = 77))))
        sawTheDelete.library.changeFolder(FOLDER)
        sawTheDelete.clock += 16 * 60_000
        sawTheDelete.dropbox.reply(
            ok(
                pageJson(
                    "c2", false,
                    deletedJson("/books/Alpha.epub"),
                    fileJson("id:A9", "Alpha.epub", "/books/Alpha.epub", hash = "SAME", size = 77),
                ),
            ),
        )
        sawTheDelete.library.sync()

        val firstMeetsTheNewFile = Harness()
        firstMeetsTheNewFile.dropbox.reply(ok(pageJson("c1", false, fileJson("id:A9", "Alpha.epub", "/books/Alpha.epub", hash = "SAME", size = 77))))
        firstMeetsTheNewFile.library.changeFolder(FOLDER)

        val oldId = sawTheDelete.cache.books.keys.single()
        val newId = firstMeetsTheNewFile.cache.books.keys.single()
        assertEquals(uuidOf("id:A1"), oldId)
        assertEquals(uuidOf("id:A9"), newId)
        assertNotEquals(oldId, newId)
    }
}

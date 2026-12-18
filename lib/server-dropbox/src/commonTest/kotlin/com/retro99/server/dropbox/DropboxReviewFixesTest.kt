package com.retro99.server.dropbox

import com.retro99.database.api.dropbox.DropboxFileState
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val FOLDER = "/books"
private const val RESET = """{"error_summary":"reset/..","error":{".tag":"reset"}}"""

class DropboxReviewFixesTest {

    private suspend fun Harness.scanned(vararg files: String): Harness {
        dropbox.reply(ok(pageJson("c1", false, *files)))
        library.changeFolder(FOLDER)
        clock += 16 * 60_000
        return this
    }

    // ---- item 2: a rejected cursor of a resumed first scan

    @Test
    fun `a resumed first scan whose cursor is rejected starts over and keeps its rows`() = runTest {
        val h = Harness()
        h.dropbox.reply(
            ok(pageJson("c1", true, fileJson("id:A1", "Alpha.epub", "/books/Alpha.epub"))),
            failure(500),
        )
        assertIs<DropboxSyncResult.Failed>(h.library.changeFolder(FOLDER))
        h.dropbox.reply(
            failure(409, RESET),
            ok(pageJson("c2", false, fileJson("id:A1", "Alpha.epub", "/books/Alpha.epub"), fileJson("id:B1", "Beta.epub", "/books/Beta.epub"))),
        )
        h.clock += 60_000
        assertEquals(DropboxSyncResult.Synced, h.library.sync())
        assertEquals(listOf("Alpha", "Beta"), h.titles())
        assertEquals(uuidOf("id:A1"), h.cache.books.values.first { it.title == "Alpha" }.uuid)
        assertEquals("c2", h.state().cursor)
        assertTrue(h.state().firstScanDone)
        // and the next sync follows the new cursor
        h.clock += 16 * 60_000
        h.dropbox.reply(ok(pageJson("c3", false)))
        assertEquals(DropboxSyncResult.Synced, h.library.sync())
        assertEquals("c3", h.state().cursor)
    }

    // ---- item 3: a known file that stops being a book, and the order inside a batch

    @Test
    fun `a known file renamed to an unsupported extension leaves the shelf`() = runTest {
        val h = Harness().scanned(fileJson("id:A1", "Alpha.epub", "/books/Alpha.epub"))
        h.dropbox.reply(ok(pageJson("c2", false, fileJson("id:A1", "Alpha.txt", "/books/Alpha.txt"))))
        assertEquals(DropboxSyncResult.Synced, h.library.sync())
        assertEquals(emptyList(), h.titles())
        assertEquals(DropboxFileState.Gone, h.files.rows.getValue(uuidOf("id:A1")).state)
    }

    @Test
    fun `a known file moved into a dot folder leaves the shelf`() = runTest {
        val h = Harness().scanned(fileJson("id:A1", "Alpha.epub", "/books/Alpha.epub"))
        h.dropbox.reply(ok(pageJson("c2", false, fileJson("id:A1", "Alpha.epub", "/books/.hidden/Alpha.epub"))))
        assertEquals(DropboxSyncResult.Synced, h.library.sync())
        assertEquals(emptyList(), h.titles())
        assertEquals(DropboxFileState.Gone, h.files.rows.getValue(uuidOf("id:A1")).state)
    }

    @Test
    fun `a file added and deleted in one batch never reaches the shelf`() = runTest {
        val h = Harness().scanned(fileJson("id:A1", "Alpha.epub", "/books/Alpha.epub"))
        h.dropbox.reply(
            ok(pageJson("c2", false, fileJson("id:N1", "New.epub", "/books/New.epub"), deletedJson("/books/New.epub"))),
        )
        assertEquals(DropboxSyncResult.Synced, h.library.sync())
        assertEquals(listOf("Alpha"), h.titles())
        assertEquals(listOf(uuidOf("id:A1")), h.present().map { it.bookUuid })
    }

    @Test
    fun `a file deleted and added again at the same path in one batch stays`() = runTest {
        val h = Harness().scanned(fileJson("id:A1", "Alpha.epub", "/books/Alpha.epub", hash = "H1"))
        h.dropbox.reply(
            ok(pageJson("c2", false, deletedJson("/books/Alpha.epub"), fileJson("id:A2", "Alpha.epub", "/books/Alpha.epub", hash = "H2"))),
        )
        assertEquals(DropboxSyncResult.Synced, h.library.sync())
        assertEquals(listOf("Alpha"), h.titles())
        assertEquals(1, h.present().size)
    }

    // ---- item 4: writes that a stop can split, adoption, titles

    @Test
    fun `a Present row whose cached book is missing is rebuilt by the next sync`() = runTest {
        val h = Harness().scanned(fileJson("id:A1", "Alpha.epub", "/books/Alpha.epub"))
        h.cache.books.clear() // a stop between the writes
        h.clock -= 15 * 60_000 // one minute after the scan: inside the 15 minutes
        h.dropbox.reply(ok(pageJson("c2", false, fileJson("id:A1", "Alpha.epub", "/books/Alpha.epub"))))
        assertEquals(DropboxSyncResult.Synced, h.library.sync())
        assertEquals(listOf("Alpha"), h.titles())
        assertEquals(uuidOf("id:A1"), h.cache.books.values.single().uuid)
    }

    @Test
    fun `a file without a content hash never takes the id of another with the same size`() = runTest {
        val h = Harness().scanned(fileJson("id:A1", "Alpha.epub", "/books/Alpha.epub", hash = "", size = 100))
        h.dropbox.reply(ok(pageJson("c2", false, deletedJson("/books/Alpha.epub"))))
        h.library.sync()
        h.clock += 16 * 60_000
        h.dropbox.reply(ok(pageJson("c3", false, fileJson("id:Z1", "Zeta.epub", "/books/Zeta.epub", hash = "", size = 100))))
        h.library.sync()
        assertEquals(listOf("Zeta"), h.titles())
        assertEquals(uuidOf("id:Z1"), h.cache.books.values.single().uuid)
    }

    @Test
    fun `a renamed file gets its new title unless a download gave it another`() = runTest {
        val h = Harness().scanned(
            fileJson("id:A1", "Alpha.epub", "/books/Alpha.epub", hash = "H"),
            fileJson("id:B1", "Beta.epub", "/books/Beta.epub", hash = "G"),
        )
        h.cache.books[uuidOf("id:B1")] = h.cache.books.getValue(uuidOf("id:B1")).copy(title = "The Real Beta")
        h.dropbox.reply(
            ok(
                pageJson(
                    "c2", false,
                    deletedJson("/books/Alpha.epub"), fileJson("id:A1", "Gamma.epub", "/books/Gamma.epub", hash = "H"),
                    deletedJson("/books/Beta.epub"), fileJson("id:B1", "Delta.epub", "/books/Delta.epub", hash = "G"),
                ),
            ),
        )
        assertEquals(DropboxSyncResult.Synced, h.library.sync())
        assertEquals(listOf("Gamma", "The Real Beta"), h.titles())
        assertNull(h.cache.books.values.firstOrNull { it.title == "Alpha" })
    }
}

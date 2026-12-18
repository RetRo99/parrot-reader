package com.retro99.server.dropbox

import com.retro99.base.server.ServerType
import com.retro99.database.api.dropbox.DropboxFileState
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val FOLDER = "/books"

class DropboxScanTest {

    private suspend fun Harness.firstScan(): Harness {
        library.changeFolder(FOLDER)
        return this
    }

    private fun Harness.scriptFirstScan() = dropbox.reply(
        ok(
            pageJson(
                "c1", true,
                folderJson("id:F", "sub", "/books/sub"),
                fileJson("id:A1", "Alpha Secret.epub", "/books/Alpha Secret.epub"),
                fileJson("id:T1", "notes.txt", "/books/notes.txt"),
                fileJson("id:M1", "old.mobi", "/books/old.mobi"),
                fileJson("id:D1", "Hidden.epub", "/books/.moon/Hidden.epub"),
                fileJson("id:D2", "._Resource.epub", "/books/._Resource.epub"),
                fileJson("id:B1", "Beta.PDF", "/books/sub/Beta.PDF"),
                """{".tag":"hologram","id":"id:Z","name":"Z"}""",
            ),
        ),
        ok(pageJson("c2", false, fileJson("id:C1", "Gamma.cbz", "/books/sub/deep/Gamma.cbz"))),
    )

    @Test
    fun `a first scan over several pages keeps only the books`() = runTest {
        val h = Harness()
        h.scriptFirstScan()
        assertEquals(DropboxSyncResult.Synced, h.library.changeFolder(FOLDER))
        assertEquals(listOf("Alpha Secret", "Beta", "Gamma"), h.titles())
        assertEquals(listOf("/2/files/list_folder", "/2/files/list_folder/continue"), h.dropbox.routes)
        assertTrue(h.dropbox.body(0).contains(""""path":"/books""""), h.dropbox.body(0))
        assertTrue(h.dropbox.body(0).contains(""""recursive":true"""))
        assertTrue(h.dropbox.body(1).contains(""""cursor":"c1""""))
        assertEquals("c2", h.state().cursor)
        assertTrue(h.state().firstScanDone)
        assertEquals(3, h.present().size)
    }

    @Test
    fun `each book is a server book with the download path and the kind`() = runTest {
        val h = Harness()
        h.scriptFirstScan()
        h.library.changeFolder(FOLDER)
        val alpha = h.cache.books.values.first { it.title == "Alpha Secret" }
        assertEquals(uuidOf("id:A1"), alpha.uuid)
        assertEquals(SERVER, alpha.serverId)
        assertEquals(ServerType.Dropbox, alpha.serverType)
        assertFalse(alpha.isLocal)
        assertTrue(alpha.hasEbook)
        assertFalse(alpha.hasAudiobook)
        assertEquals("""2/files/download?arg={"path":"id:A1"}""", alpha.ebookFilepath)
        assertEquals(100L, alpha.ebookFileSize)
        assertNull(alpha.ebookKind)
        assertNull(alpha.libraryBookId)
        assertEquals("pdf", h.cache.books.values.first { it.title == "Beta" }.ebookKind)
        assertEquals("cbz", h.cache.books.values.first { it.title == "Gamma" }.ebookKind)
        // the book id holds no name and no Dropbox id
        assertFalse(alpha.uuid.contains("A1"))
        assertEquals(32, alpha.uuid.length)
    }

    @Test
    fun `the same account gets the same book ids again`() {
        assertEquals(uuidOf("id:A1"), DropboxBookIds.bookUuid(ACCOUNT, "id:A1"))
        assertNotEquals(uuidOf("id:A1"), DropboxBookIds.bookUuid("dbid:other", "id:A1"))
    }

    @Test
    fun `a stopped first scan resumes from the saved cursor`() = runTest {
        val h = Harness()
        h.dropbox.reply(
            ok(pageJson("c1", true, fileJson("id:A1", "Alpha.epub", "/books/Alpha.epub"))),
            failure(500),
        )
        assertIs<DropboxSyncResult.Failed>(h.library.changeFolder(FOLDER))
        assertEquals(listOf("Alpha"), h.titles())
        assertEquals("c1", h.state().cursor)
        assertFalse(h.state().firstScanDone)

        h.dropbox.reply(ok(pageJson("c2", false, fileJson("id:B1", "Beta.epub", "/books/Beta.epub"))))
        h.clock += 60_000
        assertEquals(DropboxSyncResult.Synced, h.library.sync())
        assertEquals(listOf("Alpha", "Beta"), h.titles())
        assertEquals("/2/files/list_folder/continue", h.dropbox.routes.last())
        assertEquals(2, h.dropbox.routes.count { it == "/2/files/list_folder/continue" })
        assertTrue(h.dropbox.body(2).contains(""""cursor":"c1""""), h.dropbox.body(2))
        assertTrue(h.state().firstScanDone)
    }

    @Test
    fun `a rename keeps the book id and the details a download filled in`() = runTest {
        val h = Harness()
        h.dropbox.reply(ok(pageJson("c1", false, fileJson("id:A1", "Alpha.epub", "/books/Alpha.epub", hash = "H"))))
        h.library.changeFolder(FOLDER)
        val id = uuidOf("id:A1")
        h.cache.books[id] = h.cache.books.getValue(id).copy(title = "The Real Title", authors = listOf("Ann"), coverUrl = "file:///c.jpg")
        h.clock += 16 * 60_000
        h.dropbox.reply(
            ok(
                pageJson(
                    "c2", false,
                    deletedJson("/books/Alpha.epub"),
                    fileJson("id:A1", "Renamed.epub", "/books/Renamed.epub", hash = "H"),
                ),
            ),
        )
        assertEquals(DropboxSyncResult.Synced, h.library.sync())
        val book = h.cache.books.getValue(id)
        assertEquals("The Real Title", book.title)
        assertEquals(listOf("Ann"), book.authors)
        assertEquals("file:///c.jpg", book.coverUrl)
        assertEquals("/books/renamed.epub", h.files.rows.getValue(id).pathLower)
        assertEquals(DropboxFileState.Present, h.files.rows.getValue(id).state)
        assertFalse(h.files.rows.getValue(id).stale)
        assertEquals(1, h.cache.books.size)
    }

    @Test
    fun `an overwrite keeps the book id and marks it newer`() = runTest {
        val h = Harness()
        h.dropbox.reply(ok(pageJson("c1", false, fileJson("id:A1", "Alpha.epub", "/books/Alpha.epub", hash = "H1", size = 100))))
        h.library.changeFolder(FOLDER)
        h.device.copies[uuidOf("id:A1")] = "/f/a.epub" // newer only matters for a book downloaded here
        h.clock += 16 * 60_000
        h.dropbox.reply(ok(pageJson("c2", false, fileJson("id:A1", "Alpha.epub", "/books/Alpha.epub", hash = "H2", size = 250))))
        h.library.sync()
        val row = h.files.rows.getValue(uuidOf("id:A1"))
        assertTrue(row.stale)
        assertEquals("H2", row.contentHash)
        assertEquals(250L, h.cache.books.getValue(uuidOf("id:A1")).ebookFileSize)
    }

    @Test
    fun `a deleted file leaves the shelf but its row stays as gone`() = runTest {
        val h = Harness()
        h.dropbox.reply(
            ok(pageJson("c1", false, fileJson("id:A1", "Alpha.epub", "/books/Alpha.epub"), fileJson("id:B1", "Beta.epub", "/books/Beta.epub"))),
        )
        h.library.changeFolder(FOLDER)
        h.clock += 16 * 60_000
        h.dropbox.reply(ok(pageJson("c2", false, deletedJson("/books/Alpha.epub"))))
        h.library.sync()
        assertEquals(listOf("Beta"), h.titles())
        assertEquals(DropboxFileState.Gone, h.files.rows.getValue(uuidOf("id:A1")).state)
        assertEquals("Alpha.epub", h.files.rows.getValue(uuidOf("id:A1")).name)
    }

    @Test
    fun `a move split across pages is not a delete`() = runTest {
        val h = Harness()
        h.dropbox.reply(ok(pageJson("c1", false, fileJson("id:A1", "Alpha.epub", "/books/Alpha.epub", hash = "H"))))
        h.library.changeFolder(FOLDER)
        h.clock += 16 * 60_000
        h.dropbox.reply(
            ok(pageJson("c2", true, deletedJson("/books/Alpha.epub"))),
            ok(pageJson("c3", false, fileJson("id:A1", "Alpha.epub", "/books/shelf/Alpha.epub", hash = "H"))),
        )
        h.library.sync()
        assertEquals(listOf("Alpha"), h.titles())
        assertEquals(DropboxFileState.Present, h.files.rows.getValue(uuidOf("id:A1")).state)
        assertEquals("/books/shelf/alpha.epub", h.files.rows.getValue(uuidOf("id:A1")).pathLower)
        assertEquals("c3", h.state().cursor)
    }

    @Test
    fun `a deleted folder is checked by a full scan and only the true leavers go`() = runTest {
        val h = Harness()
        h.dropbox.reply(
            ok(
                pageJson(
                    "c1", false,
                    fileJson("id:A1", "Alpha.epub", "/books/sub/Alpha.epub"),
                    fileJson("id:B1", "Beta.epub", "/books/sub/Beta.epub"),
                    fileJson("id:C1", "Gamma.epub", "/books/Gamma.epub"),
                ),
            ),
        )
        h.library.changeFolder(FOLDER)
        h.clock += 16 * 60_000
        h.dropbox.reply(
            ok(pageJson("c2", false, deletedJson("/books/sub"))),
            // the full scan: the folder was moved and Alpha is listed again, Beta is really gone
            ok(pageJson("c3", false, fileJson("id:A1", "Alpha.epub", "/books/moved/Alpha.epub"), fileJson("id:C1", "Gamma.epub", "/books/Gamma.epub"))),
        )
        h.library.sync()
        assertEquals(listOf("Alpha", "Gamma"), h.titles())
        assertEquals(DropboxFileState.Gone, h.files.rows.getValue(uuidOf("id:B1")).state)
        assertEquals("/2/files/list_folder", h.dropbox.routes.last())
        assertEquals("c3", h.state().cursor)
    }

    @Test
    fun `a deleted and uploaded file with the same bytes keeps its book id`() = runTest {
        val h = Harness()
        h.dropbox.reply(ok(pageJson("c1", false, fileJson("id:A1", "Alpha.epub", "/books/Alpha.epub", hash = "SAME", size = 77))))
        h.library.changeFolder(FOLDER)
        h.clock += 16 * 60_000
        h.dropbox.reply(
            ok(
                pageJson(
                    "c2", false,
                    deletedJson("/books/Alpha.epub"),
                    fileJson("id:A9", "Alpha.epub", "/books/Alpha.epub", hash = "SAME", size = 77),
                ),
            ),
        )
        h.library.sync()
        val id = uuidOf("id:A1")
        assertEquals(listOf(id), h.cache.books.keys.toList())
        assertEquals("id:A9", h.files.rows.getValue(id).fileId)
        assertEquals("""2/files/download?arg={"path":"id:A9"}""", h.cache.books.getValue(id).ebookFilepath)
        assertEquals(DropboxFileState.Present, h.files.rows.getValue(id).state)
    }

    @Test
    fun `a new id with other bytes is a new book`() = runTest {
        val h = Harness()
        h.dropbox.reply(ok(pageJson("c1", false, fileJson("id:A1", "Alpha.epub", "/books/Alpha.epub", hash = "OLD"))))
        h.library.changeFolder(FOLDER)
        h.clock += 16 * 60_000
        h.dropbox.reply(
            ok(pageJson("c2", false, deletedJson("/books/Alpha.epub"), fileJson("id:A9", "Alpha.epub", "/books/Alpha.epub", hash = "NEW"))),
        )
        h.library.sync()
        assertEquals(listOf(uuidOf("id:A9")), h.cache.books.keys.toList())
        assertEquals(DropboxFileState.Gone, h.files.rows.getValue(uuidOf("id:A1")).state)
    }

    @Test
    fun `a reset cursor runs a full scan and marks unseen files gone`() = runTest {
        val h = Harness()
        h.dropbox.reply(
            ok(pageJson("c1", false, fileJson("id:A1", "Alpha.epub", "/books/Alpha.epub"), fileJson("id:B1", "Beta.epub", "/books/Beta.epub"))),
        )
        h.library.changeFolder(FOLDER)
        h.clock += 16 * 60_000
        h.dropbox.reply(
            failure(409, """{"error_summary":"reset/..","error":{".tag":"reset"}}"""),
            ok(pageJson("c9", false, fileJson("id:A1", "Alpha.epub", "/books/Alpha.epub"))),
        )
        assertEquals(DropboxSyncResult.Synced, h.library.sync())
        assertEquals(listOf("Alpha"), h.titles())
        assertEquals(DropboxFileState.Gone, h.files.rows.getValue(uuidOf("id:B1")).state)
        assertEquals("/2/files/list_folder", h.dropbox.routes.last())
        assertEquals("c9", h.state().cursor)
    }

    @Test
    fun `a missing folder keeps the shelf and says so`() = runTest {
        val h = Harness()
        h.dropbox.reply(ok(pageJson("c1", false, fileJson("id:A1", "Alpha.epub", "/books/Alpha.epub"))))
        h.library.changeFolder(FOLDER)
        h.clock += 16 * 60_000
        h.dropbox.reply(failure(409, """{"error_summary":"path/not_found/..","error":{".tag":"path","path":{".tag":"not_found"}}}"""))
        assertEquals(DropboxSyncResult.FolderMissing, h.library.sync())
        assertEquals(listOf("Alpha"), h.titles())
        assertTrue(h.state().folderMissing)
        assertEquals(DropboxFileState.Present, h.files.rows.getValue(uuidOf("id:A1")).state)
    }

    @Test
    fun `nothing is asked again within 15 minutes unless forced`() = runTest {
        val h = Harness()
        h.dropbox.reply(ok(pageJson("c1", false, fileJson("id:A1", "Alpha.epub", "/books/Alpha.epub"))))
        h.library.changeFolder(FOLDER)
        h.clock += 14 * 60_000
        assertEquals(DropboxSyncResult.Fresh, h.library.sync())
        assertEquals(1, h.dropbox.calls.size)
        h.dropbox.reply(ok(pageJson("c2", false)))
        assertEquals(DropboxSyncResult.Synced, h.library.sync(force = true))
        assertEquals(2, h.dropbox.calls.size)
        h.clock += 16 * 60_000
        h.dropbox.reply(ok(pageJson("c3", false)))
        assertEquals(DropboxSyncResult.Synced, h.library.sync())
    }

    @Test
    fun `without a folder nothing is asked`() = runTest {
        val h = Harness()
        assertEquals(DropboxSyncResult.NoFolder, h.library.sync())
        assertEquals(0, h.dropbox.fake.requests.size)
    }

    @Test
    fun `the whole of Dropbox can be the folder`() = runTest {
        val h = Harness()
        h.dropbox.reply(ok(pageJson("c1", false, fileJson("id:A1", "Alpha.epub", "/Alpha.epub"), fileJson("id:H", "H.epub", "/.hidden/H.epub"))))
        h.library.changeFolder("")
        assertEquals(listOf("Alpha"), h.titles())
        assertTrue(h.dropbox.body(0).contains(""""path":"""""), h.dropbox.body(0))
    }

    @Test
    fun `change folder keeps the ids of books in both folders and drops the others`() = runTest {
        val h = Harness()
        h.dropbox.reply(
            ok(pageJson("c1", false, fileJson("id:A1", "Alpha.epub", "/books/Alpha.epub"), fileJson("id:B1", "Beta.epub", "/books/Beta.epub"))),
        )
        h.library.changeFolder(FOLDER)
        val alphaId = uuidOf("id:A1")
        h.dropbox.reply(
            ok(pageJson("n1", false, fileJson("id:A1", "Alpha.epub", "/novels/Alpha.epub"), fileJson("id:N1", "New.epub", "/novels/New.epub"))),
        )
        assertEquals(DropboxSyncResult.Synced, h.library.changeFolder("/Novels"))
        assertEquals(listOf("Alpha", "New"), h.titles())
        assertTrue(alphaId in h.cache.books)
        assertEquals(DropboxFileState.Gone, h.files.rows.getValue(uuidOf("id:B1")).state)
        assertFalse(uuidOf("id:B1") in h.cache.books)
        assertEquals("/Novels", h.state().folderPath)
        assertEquals("n1", h.state().cursor)
        assertTrue(h.dropbox.body(1).contains(""""path":"/Novels""""), h.dropbox.body(1))
        assertEquals(DropboxFileState.Present, h.files.rows.getValue(alphaId).state)
    }

    @Test
    fun `a change of folder that stops halfway is finished by the next sync`() = runTest {
        val h = Harness()
        h.dropbox.reply(ok(pageJson("c1", false, fileJson("id:B1", "Beta.epub", "/books/Beta.epub"))))
        h.library.changeFolder(FOLDER)
        h.dropbox.reply(ok(pageJson("n1", true, fileJson("id:N1", "New.epub", "/novels/New.epub"))), failure(500))
        assertIs<DropboxSyncResult.Failed>(h.library.changeFolder("/novels"))
        assertTrue(h.state().rescan)
        assertTrue(uuidOf("id:B1") in h.cache.books, "the old shelf stays until the new scan has finished")
        h.clock += 60_000
        h.dropbox.reply(ok(pageJson("n2", false, fileJson("id:N1", "New.epub", "/novels/New.epub"))))
        assertEquals(DropboxSyncResult.Synced, h.library.sync())
        assertEquals(listOf("New"), h.titles())
        assertFalse(h.state().rescan)
    }
}

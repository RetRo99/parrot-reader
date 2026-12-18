package com.retro99.server.dropbox

import com.retro99.database.api.dropbox.DropboxFileState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import kotlin.coroutines.cancellation.CancellationException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DropboxCoversTest {

    private suspend fun Harness.shelf(vararg names: String) {
        unmetered = true
        dropbox.reply(
            ok(pageJson("c1", false, *names.mapIndexed { i, n -> fileJson("id:$i", n, "/books/$n", size = 5_000_000) }.toTypedArray())),
        )
        library.changeFolder("/books")
    }

    private fun Harness.book(name: String) = cache.books.values.first { it.ebookFilepath!!.contains(files.rows.values.first { r -> r.name == name }.fileId) }

    @Test
    fun `an EPUB with nothing but its file name gets title author and cover without a download`() = runTest {
        val h = Harness()
        h.shelf("Alpha.epub")
        val run = h.library.enrichCovers()
        assertEquals(DropboxCoversRun.Outcome.Finished, run.outcome)
        val book = h.book("Alpha.epub")
        assertEquals("Real title of id:0", book.title)
        assertEquals(listOf("Author of id:0"), book.authors)
        assertEquals("file:///covers/${book.uuid}", book.coverUrl)
        assertTrue(h.dropbox.fake.requests.none { it.route.startsWith("/2/files/download") })
    }

    @Test
    fun `PDF and CBZ books are not looked at`() = runTest {
        val h = Harness()
        h.shelf("Alpha.pdf", "Beta.cbz", "Gamma.EPUB")
        h.library.enrichCovers()
        assertEquals(listOf("id:2"), h.probe.calls)
        assertNull(h.book("Alpha.pdf").coverUrl)
        assertEquals("Alpha", h.book("Alpha.pdf").title)
    }

    @Test
    fun `a metered connection makes no request at all`() = runTest {
        val h = Harness()
        h.shelf("Alpha.epub")
        h.unmetered = false
        val before = h.dropbox.fake.requests.size
        val run = h.library.enrichCovers()
        assertEquals(DropboxCoversRun.Outcome.Metered, run.outcome)
        assertTrue(h.probe.calls.isEmpty())
        assertEquals(before, h.dropbox.fake.requests.size)
    }

    @Test
    fun `switching to mobile data in the middle stops the pass`() = runTest {
        val h = Harness()
        h.shelf("A.epub", "B.epub", "C.epub")
        h.probe.answer = { _, _ ->
            h.unmetered = false
            DropboxProbeResult.Skip(DropboxProbeSkip.NoPackage)
        }
        val run = h.library.enrichCovers()
        assertEquals(DropboxCoversRun.Outcome.Metered, run.outcome)
        assertTrue(h.probe.calls.size <= 2)
    }

    @Test
    fun `a restart does not fetch again what was already read`() = runTest {
        val h = Harness()
        h.shelf("A.epub", "B.epub")
        h.library.enrichCovers()
        assertEquals(2, h.probe.calls.size)
        val restarted = DropboxLibrary(SERVER, ACCOUNT, h.api, h.files, h.cache, DropboxStateStore(h.preferences) { "user" }, h.device, coverProbe = { p, s -> h.probe.read(p, s) }, network = { true }) { h.clock }
        restarted.enrichCovers()
        assertEquals(2, h.probe.calls.size)
    }

    @Test
    fun `a replaced file is read again`() = runTest {
        val h = Harness()
        h.shelf("A.epub")
        h.library.enrichCovers()
        h.dropbox.reply(ok(pageJson("c2", false, fileJson("id:0", "A.epub", "/books/A.epub", hash = "new", size = 5_000_000, rev = "r-new"))))
        h.library.sync(force = true)
        h.probe.answer = { _, _ -> DropboxProbeResult.Found("Second edition", "Someone", null, byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47)) }
        h.library.enrichCovers()
        assertEquals(2, h.probe.calls.size)
        assertEquals("Second edition", h.book("A.epub").title)
        val id = h.book("A.epub").uuid
        assertEquals(listOf(0x89.toByte(), 0x50.toByte(), 0x4E.toByte(), 0x47.toByte()), h.device.covers[id]?.toList())
        assertNotNull(h.book("A.epub").coverUrl)
    }

    @Test
    fun `a book with a copy on the device is left to the real download`() = runTest {
        val h = Harness()
        h.shelf("A.epub", "B.epub")
        val a = h.book("A.epub").uuid
        h.device.copies[a] = "/files/a.epub"
        h.library.enrichCovers()
        assertEquals(listOf("id:1"), h.probe.calls)
    }

    @Test
    fun `a download that finishes while the pass reads the book wins and is not overwritten`() = runTest {
        val h = Harness()
        h.shelf("A.epub")
        val a = h.book("A.epub").uuid
        h.probe.answer = { _, _ ->
            // the real download lands and its metadata is saved while the Range reads are still going
            h.device.copies[a] = "/files/a.epub"
            h.cache.save(SERVER, listOf(h.cache.books.getValue(a).copy(title = "Downloaded title", authors = listOf("Real author"), coverUrl = "file:///real")))
            DropboxProbeResult.Found("Range title", "Range author", null, byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 9))
        }
        h.library.enrichCovers()
        val book = h.cache.books.getValue(a)
        assertEquals("Downloaded title", book.title)
        assertEquals(listOf("Real author"), book.authors)
        assertEquals("file:///real", book.coverUrl)
        assertNull(h.device.covers[a])
    }

    @Test
    fun `details from a real download are never replaced by a later pass`() = runTest {
        val h = Harness()
        h.shelf("A.epub")
        val a = h.book("A.epub").uuid
        h.cache.save(SERVER, listOf(h.cache.books.getValue(a).copy(title = "Downloaded title", authors = listOf("Real author"), coverUrl = "file:///real")))
        h.library.enrichCovers()
        assertTrue(h.probe.calls.isEmpty())
        assertEquals("Downloaded title", h.cache.books.getValue(a).title)
    }

    @Test
    fun `a title the owner's download filled in stays when only the cover is read`() = runTest {
        val h = Harness()
        h.shelf("A.epub")
        val a = h.book("A.epub").uuid
        h.cache.save(SERVER, listOf(h.cache.books.getValue(a).copy(title = "Hand-edited title")))
        h.library.enrichCovers()
        assertEquals("Hand-edited title", h.cache.books.getValue(a).title)
    }

    @Test
    fun `after the real download its details replace the ones read through Range`() = runTest {
        val h = Harness()
        h.shelf("A.epub")
        h.library.enrichCovers()
        val a = h.book("A.epub").uuid
        h.device.copies[a] = "/files/a.epub"
        h.device.meta[a] = DropboxFileMetadata("From the file", listOf("File author"), "About", "file:///from-file")
        val shown = h.library.books().single()
        assertEquals("From the file", shown.title)
        assertEquals(listOf("File author"), shown.authors)
        assertEquals("file:///from-file", shown.coverUrl)
    }

    @Test
    fun `a book with no cover keeps the plain cover and is not asked again`() = runTest {
        val h = Harness()
        h.shelf("A.epub")
        h.probe.answer = { _, _ -> DropboxProbeResult.Found("Only a title", null, null, null) }
        h.library.enrichCovers()
        h.library.enrichCovers()
        assertEquals("Only a title", h.book("A.epub").title)
        assertNull(h.book("A.epub").coverUrl)
        assertEquals(1, h.probe.calls.size)
    }

    @Test
    fun `a file Parrot cannot read is skipped quietly and never asked again for that revision`() = runTest {
        val h = Harness()
        h.shelf("A.epub")
        h.probe.answer = { _, _ -> DropboxProbeResult.Skip(DropboxProbeSkip.Zip64) }
        val run = h.library.enrichCovers()
        h.library.enrichCovers()
        assertEquals(DropboxCoversRun.Outcome.Finished, run.outcome)
        assertEquals(1, run.skipped)
        assertEquals(1, h.probe.calls.size)
        assertEquals("A", h.book("A.epub").title)
    }

    @Test
    fun `a failing book is tried once a pass and given up after three passes`() = runTest {
        val h = Harness()
        h.shelf("Bad.epub", "Good.epub")
        h.probe.answer = { path, _ ->
            if (path == "id:0") throw DropboxException.Http(206, "range")
            DropboxProbeResult.Found("Fine", null, null, null)
        }
        repeat(5) { h.library.enrichCovers() }
        assertEquals(3, h.probe.calls.count { it == "id:0" })
        assertEquals(1, h.probe.calls.count { it == "id:1" })
        assertEquals("Fine", h.book("Good.epub").title)
    }

    @Test
    fun `at most four books are read at a time`() = runTest {
        val h = Harness()
        h.shelf("A.epub", "B.epub", "C.epub", "D.epub", "E.epub")
        h.probe.answer = { _, _ ->
            repeat(3) { yield() }
            DropboxProbeResult.Found("T", null, null, null)
        }
        h.library.enrichCovers()
        assertEquals(5, h.probe.calls.size)
        assertEquals(4, h.probe.maxInFlight)
    }

    @Test
    fun `a rate limit stops the pass and waits for the time Dropbox named`() = runTest {
        val h = Harness()
        h.shelf("A.epub", "B.epub", "C.epub", "D.epub")
        h.probe.answer = { _, _ -> throw DropboxException.RateLimited(30_000) }
        val run = h.library.enrichCovers()
        assertEquals(DropboxCoversRun.Outcome.RateLimited, run.outcome)
        val callsAtStop = h.probe.calls.size
        assertTrue(callsAtStop <= 4)
        // too early: nothing asked
        h.clock += 29_000
        assertEquals(DropboxCoversRun.Outcome.Waiting, h.library.enrichCovers().outcome)
        assertEquals(callsAtStop, h.probe.calls.size)
        // later: the pass resumes, and a rate limit is not counted as a failure of the book
        h.probe.answer = { _, _ -> DropboxProbeResult.Found("T", null, null, null) }
        h.clock += 2_000
        assertEquals(DropboxCoversRun.Outcome.Finished, h.library.enrichCovers().outcome)
        assertTrue(h.cache.books.values.all { it.title == "T" })
    }

    @Test
    fun `a server that ignores Range ends the pass without counting against the books`() = runTest {
        val h = Harness()
        h.shelf("A.epub", "B.epub")
        h.probe.answer = { _, _ -> throw DropboxException.RangeUnsupported() }
        assertEquals(DropboxCoversRun.Outcome.RangeUnsupported, h.library.enrichCovers().outcome)
        h.probe.answer = { _, _ -> DropboxProbeResult.Found("T", null, null, null) }
        h.library.enrichCovers()
        assertEquals(2, h.cache.books.values.count { it.title == "T" })
    }

    @Test
    fun `cancellation is passed on and the book is not marked failed`() = runTest {
        val h = Harness()
        h.shelf("A.epub")
        h.probe.answer = { _, _ -> throw CancellationException("stop") }
        assertFailsWith<CancellationException> { h.library.enrichCovers() }
        h.probe.answer = { _, _ -> DropboxProbeResult.Found("T", null, null, null) }
        h.library.enrichCovers()
        assertEquals("T", h.book("A.epub").title)
    }

    @Test
    fun `the pass does not hold the sync lock while it reads`() = runTest {
        val h = Harness()
        h.shelf("A.epub")
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        h.probe.answer = { _, _ ->
            started.complete(Unit)
            release.await()
            DropboxProbeResult.Found("T", null, null, null)
        }
        val pass = async(start = CoroutineStart.UNDISPATCHED) { h.library.enrichCovers() }
        started.await()
        h.dropbox.reply(ok(pageJson("c2", false)))
        assertEquals(DropboxSyncResult.Synced, h.library.sync(force = true))
        assertEquals(1, h.library.books().size)
        release.complete(Unit)
        pass.await()
    }

    @Test
    fun `Disconnect ends a running pass and leaves no cover or ledger behind`() = runTest {
        val h = Harness()
        h.shelf("A.epub", "B.epub")
        val started = CompletableDeferred<Unit>()
        h.probe.answer = { _, _ ->
            started.complete(Unit)
            CompletableDeferred<Unit>().await()
            DropboxProbeResult.Found("T", null, null, byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 1))
        }
        val pass = async(start = CoroutineStart.UNDISPATCHED) { runCatching { h.library.enrichCovers() } }
        started.await()
        val ids = h.cache.books.keys.toList()
        h.library.stopCovers()
        pass.await()
        h.clearer().clearDataForServer(SERVER)
        assertTrue(h.device.covers.isEmpty())
        assertTrue(h.device.removed.containsAll(ids))
        assertEquals(emptyMap(), h.states.coverLedger.entries(SERVER))
        assertTrue(h.cache.books.isEmpty())
    }

    @Test
    fun `covers saved earlier are removed when the server is disconnected`() = runTest {
        val h = Harness()
        h.shelf("A.epub")
        h.library.enrichCovers()
        assertEquals(1, h.device.covers.size)
        h.clearer().clearDataForServer(SERVER)
        assertTrue(h.device.covers.isEmpty())
        assertEquals(emptyMap(), h.states.coverLedger.entries(SERVER))
    }

    @Test
    fun `nothing is saved after Disconnect has taken the folder away`() = runTest {
        val h = Harness()
        h.shelf("A.epub")
        h.probe.answer = { _, _ ->
            h.states.update(SERVER) { it.copy(folderPath = null) }
            DropboxProbeResult.Found("T", null, null, byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 1))
        }
        h.library.enrichCovers()
        assertTrue(h.device.covers.isEmpty())
        assertNotNull(h.cache.books.values.firstOrNull())
        assertEquals("A", h.cache.books.values.first().title)
    }

    @Test
    fun `a book that left Dropbox is not read`() = runTest {
        val h = Harness()
        h.shelf("A.epub")
        val row = h.files.rows.values.first()
        h.files.rows[row.bookUuid] = row.copy(state = DropboxFileState.Gone)
        h.library.enrichCovers()
        assertTrue(h.probe.calls.isEmpty())
    }

    private suspend fun Harness.replaced() {
        dropbox.reply(ok(pageJson("c2", false, fileJson("id:0", "A.epub", "/books/A.epub", hash = "new", size = 5_000_000, rev = "r-new"))))
        library.sync(force = true)
    }

    @Test
    fun `a network error stops the pass and does not use up the tries of a book`() = runTest {
        val h = Harness()
        h.shelf("A.epub", "B.epub", "C.epub")
        h.probe.answer = { _, _ -> throw DropboxException.Network() }
        h.library.enrichCovers()
        assertTrue(h.probe.calls.size <= 2, "the pass stops at the first network error")
        repeat(5) { h.library.enrichCovers() }
        assertEquals(emptyMap(), h.states.coverLedger.entries(SERVER))
        h.probe.answer = { _, _ -> DropboxProbeResult.Found("Fine", null, null, null) }
        h.library.enrichCovers()
        listOf("A.epub", "B.epub", "C.epub").forEach { assertEquals("Fine", h.book(it).title) }
    }

    @Test
    fun `a server error from Dropbox does not use up the tries of a book`() = runTest {
        val h = Harness()
        h.shelf("A.epub")
        h.probe.answer = { _, _ -> throw DropboxException.Http(503) }
        repeat(5) { h.library.enrichCovers() }
        assertEquals(emptyMap(), h.states.coverLedger.entries(SERVER))
        h.probe.answer = { _, _ -> DropboxProbeResult.Found("Fine", null, null, null) }
        h.library.enrichCovers()
        assertEquals("Fine", h.book("A.epub").title)
    }

    @Test
    fun `a replaced file that failed once after a Range read is tried again`() = runTest {
        val h = Harness()
        h.shelf("A.epub")
        h.library.enrichCovers()
        h.replaced()
        h.probe.answer = { _, _ -> throw DropboxException.Http(206, "range") }
        h.library.enrichCovers()
        h.probe.answer = { _, _ -> DropboxProbeResult.Found("Third edition", null, null, null) }
        h.library.enrichCovers()
        assertEquals("Third edition", h.book("A.epub").title)
    }

    @Test
    fun `a Skip is not recorded after Disconnect has taken the folder away`() = runTest {
        val h = Harness()
        h.shelf("A.epub")
        h.probe.answer = { _, _ ->
            h.states.update(SERVER) { it.copy(folderPath = null) }
            DropboxProbeResult.Skip(DropboxProbeSkip.NotZip)
        }
        h.library.enrichCovers()
        assertEquals(emptyMap(), h.states.coverLedger.entries(SERVER))
    }

    @Test
    fun `a failure is not recorded after Disconnect has taken the folder away`() = runTest {
        val h = Harness()
        h.shelf("A.epub")
        h.probe.answer = { _, _ ->
            h.states.update(SERVER) { it.copy(folderPath = null) }
            throw DropboxException.Http(206, "range")
        }
        h.library.enrichCovers()
        assertEquals(emptyMap(), h.states.coverLedger.entries(SERVER))
    }

    @Test
    fun `signing out of everything ends a running pass and leaves no ledger entry`() = runTest {
        val h = Harness()
        h.shelf("A.epub", "B.epub")
        val started = CompletableDeferred<Unit>()
        h.probe.answer = { _, _ ->
            started.complete(Unit)
            CompletableDeferred<Unit>().await()
            DropboxProbeResult.Found("T", null, null, byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 1))
        }
        val pass = async(start = CoroutineStart.UNDISPATCHED) { runCatching { h.library.enrichCovers() } }
        started.await()
        h.clearer().clearAllData()
        assertTrue(pass.isCompleted, "the pass was stopped")
        assertEquals(emptyMap(), h.states.coverLedger.entries(SERVER))
        assertTrue(h.device.covers.isEmpty())
    }

    @Test
    fun `a replaced file with no cover drops the cover the Range read made`() = runTest {
        val h = Harness()
        h.shelf("A.epub")
        h.library.enrichCovers()
        val id = h.book("A.epub").uuid
        assertNotNull(h.book("A.epub").coverUrl)
        h.replaced()
        h.probe.answer = { _, _ -> DropboxProbeResult.Found("Second edition", null, null, null) }
        h.library.enrichCovers()
        assertEquals("Second edition", h.book("A.epub").title)
        assertNull(h.book("A.epub").coverUrl)
        assertNull(h.device.covers[id])
    }
}

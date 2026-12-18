package com.retro99.reader.data.source

import com.github.michaelbull.result.Err
import com.github.michaelbull.result.Ok
import com.retro99.base.result.AppError
import com.retro99.base.file.sha256Hex
import com.retro99.base.result.AppResult
import com.retro99.books.data.calculateFileContentHash
import com.retro99.books.domain.model.BookType
import com.retro99.reader.domain.audio.audioTrackFileOrder
import io.ktor.http.HeadersBuilder
import io.ktor.util.reflect.TypeInfo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import okio.IOException
import okio.FileSystem
import okio.Path.Companion.toOkioPath
import okio.openZip
import retro99.network.api.DownloadRequest
import retro99.network.api.DownloadTap
import retro99.network.api.NetworkClient
import retro99.network.api.QueryParamsScope
import java.io.ByteArrayOutputStream
import java.io.File
import java.lang.management.ManagementFactory
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EbookFilesTest {

    private val root: File = Files.createTempDirectory("ebooks").toFile()
    private val files = EbookFiles(FileSystem.SYSTEM, { root.toOkioPath() }, FileSystem.SYSTEM::openZip)
    private val book = "book-1"
    private val trackDir get() = File(root, "${book}_audiobook")
    private val zipFile get() = File(root, "${book}_audiobook.epub")

    @AfterTest
    fun cleanUp() {
        root.deleteRecursively()
    }

    @Test
    fun `a Storyteller zip of several mp3s unpacks in Storyteller's track order`() = runTest {
        // Given: Storyteller's own entry order, which is also its readingOrder
        val zip = storytellerZip(
            "00001-00001.mp3" to "one",
            "00002-00001.mp3" to "two",
            "00010-00001.mp3" to "ten",
        )

        // When
        val result = files.downloadEbook(AUDIOBOOK_PATH, book, BookType.AUDIOBOOK, FakeNetworkClient(AUDIOBOOK_URL_PATH to zip))

        // Then
        assertEquals(Ok(trackDir.absolutePath), result)
        assertEquals(listOf("one", "two", "ten"), playlistContents())
        assertEquals(listOf("01.mp3", "02.mp3", "03.mp3"), playlistNames())
        assertFalse(zipFile.exists(), "zip left behind")
    }

    @Test
    fun `a download with progress unpacks too`() = runTest {
        // Given
        val zip = storytellerZip("a.m4b" to "first", "b.m4b" to "second")

        // When
        val result = files.downloadEbookWithProgress(
            AUDIOBOOK_PATH, book, BookType.AUDIOBOOK, FakeNetworkClient(AUDIOBOOK_URL_PATH to zip),
        ) { _, _ -> }

        // Then
        assertEquals(Ok(trackDir.absolutePath), result)
        assertEquals(listOf("first", "second"), playlistContents())
        assertFalse(zipFile.exists(), "zip left behind")
    }

    @Test
    fun `non-audio entries are skipped`() = runTest {
        // Given
        val zip = storytellerZip(
            "cover.jpg" to "jpg",
            "manifest.json" to "{}",
            "Part 1/" to "",
            "Part 1/01.mp3" to "one",
            "notes.txt" to "txt",
            "02.M4A" to "two",
        )

        // When
        files.downloadEbook(AUDIOBOOK_PATH, book, BookType.AUDIOBOOK, FakeNetworkClient(AUDIOBOOK_URL_PATH to zip))

        // Then
        assertEquals(listOf("one", "two"), playlistContents())
    }

    @Test
    fun `a zip-slip entry name is refused`() = runTest {
        // Given
        val zip = storytellerZip("01.mp3" to "one", "../x.mp3" to "evil")

        // When
        val result = files.downloadEbook(AUDIOBOOK_PATH, book, BookType.AUDIOBOOK, FakeNetworkClient(AUDIOBOOK_URL_PATH to zip))

        // Then
        assertTrue(result.isErr, "expected an error, got $result")
        assertFalse(File(root, "x.mp3").exists(), "wrote outside the folder")
        assertFalse(trackDir.exists(), "folder left behind")
        assertFalse(zipFile.exists(), "zip left behind")
        assertEquals(emptyList(), root.list().orEmpty().toList())
    }

    @Test
    fun `a broken zip leaves no folder and no zip`() = runTest {
        // Given: a zip cut short, so it has no central directory
        val whole = storytellerZip("01.mp3" to "x".repeat(4096), "02.mp3" to "y".repeat(4096))
        val broken = whole.copyOf(whole.size / 2)

        // When
        val result = files.downloadEbook(AUDIOBOOK_PATH, book, BookType.AUDIOBOOK, FakeNetworkClient(AUDIOBOOK_URL_PATH to broken))

        // Then
        assertTrue(result.isErr, "expected an error, got $result")
        assertEquals(emptyList(), root.list().orEmpty().toList())
        assertFalse(files.isEbookCached(book, BookType.AUDIOBOOK))
    }

    @Test
    fun `a zip with no audio is an error`() = runTest {
        // Given
        val zip = storytellerZip("cover.jpg" to "jpg")

        // When
        val result = files.downloadEbook(AUDIOBOOK_PATH, book, BookType.AUDIOBOOK, FakeNetworkClient(AUDIOBOOK_URL_PATH to zip))

        // Then
        assertTrue(result.isErr, "expected an error, got $result")
        assertEquals(emptyList(), root.list().orEmpty().toList())
    }

    @Test
    fun `a single-track audiobook sent as the bare audio file becomes track 01`() = runTest {
        // Given: Storyteller sends one audio file itself, not a zip
        val audio = "ID3 single track".toByteArray()

        // When
        val result = files.downloadEbook(AUDIOBOOK_PATH, book, BookType.AUDIOBOOK, FakeNetworkClient(AUDIOBOOK_URL_PATH to audio))

        // Then
        assertEquals(Ok(trackDir.absolutePath), result)
        assertEquals(listOf("01"), playlistNames())
        assertEquals(listOf("ID3 single track"), playlistContents())
        assertFalse(zipFile.exists(), "single file left behind")
    }

    @Test
    fun `an old zip already on the phone becomes a playable folder on open`() {
        // Given: a download from before the fix
        zipFile.writeBytes(storytellerZip("1.mp3" to "one", "2.mp3" to "two"))

        // When
        val path = files.getCachedEbookPath(book, BookType.AUDIOBOOK)

        // Then
        assertEquals(trackDir.absolutePath, path)
        assertEquals(listOf("one", "two"), playlistContents())
        assertFalse(zipFile.exists(), "zip left behind")
    }

    @Test
    fun `deleteEbookCache removes a stray zip next to the folder`() {
        // Given
        trackDir.mkdirs()
        File(trackDir, "01.mp3").writeText("one")
        zipFile.writeBytes(storytellerZip("1.mp3" to "one"))

        // When
        val deleted = files.deleteEbookCache(book, BookType.AUDIOBOOK)

        // Then
        assertTrue(deleted)
        assertFalse(trackDir.exists(), "folder left behind")
        assertFalse(zipFile.exists(), "stray zip left behind")
    }

    @Test
    fun `the Audiobookshelf multi-file path is unchanged`() = runTest {
        // Given: one track's bytes even look like a zip; it must not be unpacked
        val zipLooking = storytellerZip("inner.mp3" to "inner")
        val network = FakeNetworkClient("/api/items/i/file/1" to "first".toByteArray(), "/api/items/i/file/2" to zipLooking)

        // When
        val result = files.downloadEbook("/api/items/i/file/1|/api/items/i/file/2", book, BookType.AUDIOBOOK, network)

        // Then
        assertEquals(Ok(trackDir.absolutePath), result)
        assertEquals(listOf("01", "02"), playlistNames())
        assertEquals("first", File(trackDir, "01").readText())
        assertTrue(File(trackDir, "02").readBytes().contentEquals(zipLooking))
        assertEquals(listOf("${book}_audiobook"), root.list().orEmpty().toList())
    }

    @Test
    fun `an ebook download stays one file`() = runTest {
        // Given: an epub is a zip too; only audiobooks are unpacked
        val epub = storytellerZip("mimetype" to "application/epub+zip")

        // When
        val result = files.downloadEbook("/api/v2/books/b/files?format=ebook", book, BookType.EBOOK, FakeNetworkClient("/api/v2/books/b/files" to epub))

        // Then
        val single = File(root, "${book}_ebook.epub")
        assertEquals(Ok(single.absolutePath), result)
        assertTrue(single.readBytes().contentEquals(epub))
    }

    @Test
    fun `an ebook download that is a PDF is named and found as a pdf`() = runTest {
        // Given: Audiobookshelf sends a PDF ebook from the same kind of path as an epub
        val pdf = "%PDF-1.4\n%test\n".encodeToByteArray()

        // When
        val result = files.downloadEbook("/api/items/b/file/7", book, BookType.EBOOK, FakeNetworkClient("/api/items/b/file/7" to pdf))

        // Then
        val single = File(root, "${book}_ebook.pdf")
        assertEquals(Ok(single.absolutePath), result)
        assertTrue(single.readBytes().contentEquals(pdf))
        assertFalse(File(root, "${book}_ebook.epub").exists())
        assertEquals(single.absolutePath, files.getCachedEbookPath(book, BookType.EBOOK))
        assertTrue(files.isEbookCached(book, BookType.EBOOK))
        assertTrue(files.deleteEbookCache(book, BookType.EBOOK))
        assertFalse(single.exists())
    }

    @Test
    fun `an ebook download that is a comic is named as a cbz`() = runTest {
        // Given
        val cbz = storytellerZip("001.jpg" to "page one", "002.jpg" to "page two")

        // When
        val result = files.downloadEbook("/api/items/b/file/8", book, BookType.EBOOK, FakeNetworkClient("/api/items/b/file/8" to cbz))

        // Then
        val single = File(root, "${book}_ebook.cbz")
        assertEquals(Ok(single.absolutePath), result)
        assertEquals(single.absolutePath, files.getCachedEbookPath(book, BookType.EBOOK))
    }

    @Test
    fun `a large entry is streamed, not read whole into memory`() {
        // Given: one 64 MB track
        val size = 64 * 1024 * 1024
        val source = File(root, "large.zip")
        ZipOutputStream(source.outputStream().buffered()).use { zip ->
            zip.putNextEntry(ZipEntry("00001-00001.m4b"))
            val chunk = ByteArray(64 * 1024) { index -> (index % 251).toByte() }
            repeat(size / chunk.size) { zip.write(chunk) }
            zip.closeEntry()
        }
        val target = File(root, "large")
        val threads = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
        val thread = Thread.currentThread().id
        val before = threads.getThreadAllocatedBytes(thread)

        // When
        val unpacked = files.unpackAudiobookArchive(source.toOkioPath(), target.toOkioPath())

        // Then
        val allocated = threads.getThreadAllocatedBytes(thread) - before
        assertTrue(unpacked)
        assertEquals(size.toLong(), File(target, "01.m4b").length())
        assertTrue(allocated < size / 4, "allocated $allocated bytes for a $size-byte entry")
    }

    @Test
    fun `stored paths are the names both phones always saved`() = runTest {
        // Given: known vectors; these strings are in the database (iPhone joined them as "$dir/$name")
        val network = FakeNetworkClient(
            "/api/items/b/file/1" to "PK-not-really".toByteArray(),
            "/a/1" to "one".toByteArray(),
            "/a/2" to "two".toByteArray(),
        )

        // When
        val epub = files.downloadEbook("/api/items/b/file/1", book, BookType.EBOOK, network)
        val multi = files.downloadEbook("/a/1|/a/2", book, BookType.AUDIOBOOK, network)

        // Then
        assertEquals(Ok("$root/book-1_ebook.epub"), epub)
        assertEquals(Ok("$root/book-1_audiobook"), multi)
        assertEquals(listOf("01", "02"), playlistNames())
    }

    @Test
    fun `a download that fails mid-stream leaves nothing that counts as cached`() = runTest {
        // Given
        val pdf = "%PDF-1.4\n${"x".repeat(4096)}".encodeToByteArray()
        val network = FakeNetworkClient("/api/items/b/file/7" to pdf, failing = setOf("/api/items/b/file/7"))

        // When
        val result = files.downloadEbook("/api/items/b/file/7", book, BookType.EBOOK, network)

        // Then
        assertTrue(result.isErr, "expected an error, got $result")
        assertFalse(files.isEbookCached(book, BookType.EBOOK))
        assertEquals(emptyList(), root.list().orEmpty().toList())
    }

    @Test
    fun `a cancelled download leaves nothing that counts as cached`() = runTest {
        // Given
        val epub = storytellerZip("mimetype" to "application/epub+zip")
        val network = FakeNetworkClient("/b" to epub, failing = setOf("/b"), failure = CancellationException("left the screen"))

        // When
        assertFailsWith<CancellationException> { files.downloadEbook("/b", book, BookType.EBOOK, network) }

        // Then
        assertFalse(files.isEbookCached(book, BookType.EBOOK))
        assertEquals(emptyList(), root.list().orEmpty().toList())
    }

    @Test
    fun `a multi-file download that fails on a later track leaves no folder`() = runTest {
        // Given
        val network = FakeNetworkClient("/a/1" to "one".toByteArray(), "/a/2" to "two-two".toByteArray(), failing = setOf("/a/2"))

        // When
        val result = files.downloadEbook("/a/1|/a/2", book, BookType.AUDIOBOOK, network)

        // Then
        assertTrue(result.isErr, "expected an error, got $result")
        assertFalse(files.isEbookCached(book, BookType.AUDIOBOOK))
        assertEquals(emptyList(), root.list().orEmpty().toList())
    }

    @Test
    fun `an old audiobook that cannot be unpacked stays downloaded`() {
        // Given: an old one-file download whose zip is cut short
        val whole = storytellerZip("01.mp3" to "x".repeat(4096), "02.mp3" to "y".repeat(4096))
        zipFile.writeBytes(whole.copyOf(whole.size / 2))

        // When
        val path = files.getCachedEbookPath(book, BookType.AUDIOBOOK)

        // Then
        assertNull(path)
        assertTrue(zipFile.exists(), "the download was deleted")
        assertTrue(files.isEbookCached(book, BookType.AUDIOBOOK))
        assertEquals(listOf(zipFile.name), root.list().orEmpty().toList())
    }

    @Test
    fun `the background-download hook's file is named by kind and an audiobook unpacked once`() = runTest {
        // Given: iPhone's background session takes every download; Parrot's own client is never used
        val pdf = "%PDF-1.4\n%test\n".encodeToByteArray()
        val zip = storytellerZip("a.mp3" to "first", "b.mp3" to "second")
        val calls = mutableListOf<String>()
        val destinations = mutableListOf<String>()
        val hooked = EbookFiles(FileSystem.SYSTEM, { root.toOkioPath() }, FileSystem.SYSTEM::openZip) { path, destination, _ ->
            calls += path
            destinations += destination
            File(destination).writeBytes(if (path == "/pdf") pdf else zip)
            true
        }

        // When
        val ebook = hooked.downloadEbook("/pdf", book, BookType.EBOOK, FakeNetworkClient())
        val audiobook = hooked.downloadEbook("/zip", book, BookType.AUDIOBOOK, FakeNetworkClient())

        // Then
        assertEquals(Ok(File(root, "${book}_ebook.pdf").absolutePath), ebook)
        assertEquals(Ok(trackDir.absolutePath), audiobook)
        assertEquals(listOf("first", "second"), playlistContents())
        assertEquals(trackDir.absolutePath, hooked.getCachedEbookPath(book, BookType.AUDIOBOOK))
        assertEquals(listOf("first", "second"), playlistContents())
        assertEquals(listOf("/pdf", "/zip"), calls)
        // A background download that ends after a relaunch must land where the app looks, not in a .part.
        assertEquals(listOf(File(root, "${book}_ebook.epub").absolutePath, File(root, "${book}_audiobook.epub").absolutePath), destinations)
        assertEquals(listOf("${book}_audiobook", "${book}_ebook.pdf"), root.list().orEmpty().sorted())
    }

    @Test
    fun `the background-download hook fetches each track of a multi-file download`() = runTest {
        // Given
        val calls = mutableListOf<String>()
        val hooked = EbookFiles(FileSystem.SYSTEM, { root.toOkioPath() }, FileSystem.SYSTEM::openZip) { path, destination, _ ->
            calls += path
            File(destination).writeText("track $path")
            true
        }

        // When
        val result = hooked.downloadEbook("/a/1|/a/2", book, BookType.AUDIOBOOK, FakeNetworkClient())

        // Then
        assertEquals(Ok(trackDir.absolutePath), result)
        assertEquals(listOf("01", "02"), playlistNames())
        assertEquals(listOf("track /a/1", "track /a/2"), playlistContents())
        assertEquals(listOf("/a/1", "/a/2"), calls)
        assertEquals(listOf("${book}_audiobook"), root.list().orEmpty().toList())
    }

    @Test
    fun `a download with headers stays in the app network client`() = runTest {
        val path = "/book"
        val contents = "book bytes".encodeToByteArray()
        val network = FakeNetworkClient(path to contents, backgroundHeaders = mapOf("X-Proxy-Header" to "fixture"))
        var backgroundCalls = 0
        val hooked = EbookFiles(FileSystem.SYSTEM, { root.toOkioPath() }, FileSystem.SYSTEM::openZip) { _, _, _ ->
            backgroundCalls++
            false
        }

        val result = hooked.downloadEbook(path, book, BookType.EBOOK, network)

        val downloaded = File(root, "${book}_ebook.epub")
        assertEquals(Ok(downloaded.absolutePath), result)
        assertEquals(contents.decodeToString(), downloaded.readText())
        assertEquals(0, backgroundCalls)
    }

    // ---- the fingerprint of what was written (stage S3)

    private class Seen {
        val all = mutableListOf<DownloadedFingerprint>()
        val sink: suspend (DownloadedFingerprint) -> Unit = { all += it }
    }

    private fun hexSha256(file: File): String = FileSystem.SYSTEM.sha256Hex(file.toOkioPath())

    private fun hexSha256(bytes: ByteArray): String = okio.Buffer().write(bytes).sha256().hex()

    @Test
    fun `an ebook's fingerprint is its content hash, taken as the bytes were written`() = runTest {
        val body = "%PDF-1.4\n".toByteArray() + ByteArray(5000) { (it * 7).toByte() }
        val seen = Seen()

        val result = files.downloadEbook("/api/book?x=1", book, BookType.EBOOK, FakeNetworkClient("/api/book" to body), seen.sink)

        // A PDF is renamed by its kind: the fingerprint is still the bytes of the finished file.
        val finished = File(root, "${book}_ebook.pdf")
        assertEquals(Ok(finished.absolutePath), result)
        val fingerprint = seen.all.single()
        assertEquals(calculateFileContentHash(finished.absolutePath), fingerprint.hash)
        assertEquals("sha-256-v1", fingerprint.algorithm)
        assertEquals(body.size.toLong(), fingerprint.size)
    }

    @Test
    fun `a retried request that starts the file over does not mix the two attempts`() = runTest {
        val body = ByteArray(300) { it.toByte() }
        val seen = Seen()

        files.downloadEbook("/b", book, BookType.EBOOK, FakeNetworkClient("/b" to body, tapFlaw = FakeNetworkClient.TapFlaw.Retried), seen.sink)

        assertEquals(hexSha256(body), seen.all.single().hash)
    }

    @Test
    fun `a tap that saw fewer bytes than the file holds falls back to hashing the file`() = runTest {
        val body = ByteArray(300) { it.toByte() }
        val seen = Seen()

        files.downloadEbook("/b", book, BookType.EBOOK, FakeNetworkClient("/b" to body, tapFlaw = FakeNetworkClient.TapFlaw.DropsLastPiece), seen.sink)

        assertEquals(hexSha256(body), seen.all.single().hash)
    }

    @Test
    fun `a failed or cancelled download has no fingerprint`() = runTest {
        val seen = Seen()
        files.downloadEbook("/b", book, BookType.EBOOK, FakeNetworkClient("/b" to ByteArray(200), failing = setOf("/b")), seen.sink)
        assertFailsWith<CancellationException> {
            files.downloadEbook("/b", book, BookType.EBOOK, FakeNetworkClient("/b" to ByteArray(200), failing = setOf("/b"), failure = CancellationException("stop")), seen.sink)
        }
        assertEquals(emptyList(), seen.all)
    }

    @Test
    fun `a download the system finished in the background is hashed from the finished file`() = runTest {
        val body = ByteArray(2048) { (it * 3).toByte() }
        val hooked = EbookFiles(FileSystem.SYSTEM, { root.toOkioPath() }, FileSystem.SYSTEM::openZip) { _, destination, _ ->
            File(destination).writeBytes(body)
            true
        }
        val seen = Seen()

        hooked.downloadEbook("/x", book, BookType.EBOOK, FakeNetworkClient(), seen.sink)

        assertEquals(hexSha256(body), seen.all.single().hash)
        assertEquals(body.size.toLong(), seen.all.single().size)
    }

    @Test
    fun `a narrated epub is fingerprinted as the file it is`() = runTest {
        val body = ByteArray(900) { (it % 13).toByte() }
        val seen = Seen()

        files.downloadEbook("/r", book, BookType.READALOUD, FakeNetworkClient("/r" to body), seen.sink)

        assertEquals("sha-256-v1", seen.all.single().algorithm)
        assertEquals(hexSha256(body), seen.all.single().hash)
    }

    @Test
    fun `a Storyteller audiobook is fingerprinted by its unpacked tracks in the library's track-list form`() = runTest {
        val zip = storytellerZip("00001.mp3" to "first track", "00002.m4a" to "second")
        val seen = Seen()

        files.downloadEbook(AUDIOBOOK_PATH, book, BookType.AUDIOBOOK, FakeNetworkClient(AUDIOBOOK_URL_PATH to zip), seen.sink)

        val lines = listOf("0001.mp3" to "first track", "0002.m4a" to "second").joinToString("\n") { (name, text) ->
            "$name\t${text.length}\t${hexSha256(text.toByteArray())}"
        }
        val fingerprint = seen.all.single()
        assertEquals("tracks-sha-256-v1", fingerprint.algorithm)
        assertEquals(hexSha256(lines.toByteArray()), fingerprint.hash)
        assertEquals("first track".length + "second".length.toLong(), fingerprint.size)
        // The tracks on disk are what was fingerprinted.
        assertEquals(listOf("first track", "second"), playlistContents())
    }

    @Test
    fun `an Audiobookshelf audiobook of several downloads is fingerprinted from each track as it was written`() = runTest {
        val first = ByteArray(40) { 1 }
        val second = ByteArray(60) { 2 }
        val seen = Seen()

        files.downloadEbook("/a/1|/a/2", book, BookType.AUDIOBOOK, FakeNetworkClient("/a/1" to first, "/a/2" to second), seen.sink)

        // The tracks are saved without an extension, so their line names end in a dot.
        val lines = listOf(first, second).mapIndexed { index, bytes -> "000${index + 1}.\t${bytes.size}\t${hexSha256(bytes)}" }.joinToString("\n")
        assertEquals(hexSha256(lines.toByteArray()), seen.all.single().hash)
        assertEquals("tracks-sha-256-v1", seen.all.single().algorithm)
        assertEquals(100L, seen.all.single().size)
    }

    @Test
    fun `Audiobookshelf tracks keep the extension their paths name so their fingerprint equals an import of the same tracks`() = runTest {
        // QA-BUG-0592: the path carries `ext` (from the track's file name or mime type); the server never sees it.
        val first = ByteArray(40) { 1 }
        val second = ByteArray(60) { 2 }
        val seen = Seen()

        files.downloadEbook("/a/1?ext=mp3|/a/2?ext=m4a", book, BookType.AUDIOBOOK, FakeNetworkClient("/a/1" to first, "/a/2" to second), seen.sink)

        assertEquals(listOf("01.mp3", "02.m4a"), trackDir.list()!!.sorted())
        val lines = listOf("0001.mp3" to first, "0002.m4a" to second).joinToString("\n") { (name, bytes) -> "$name\t${bytes.size}\t${hexSha256(bytes)}" }
        assertEquals(hexSha256(lines.toByteArray()), seen.all.single().hash)
    }

    @Test
    fun `an Audiobookshelf audiobook of one file keeps its extension too`() = runTest {
        val bytes = ByteArray(80) { 3 }
        val seen = Seen()

        files.downloadEbook("/a/1?ext=m4b", book, BookType.AUDIOBOOK, FakeNetworkClient("/a/1" to bytes), seen.sink)

        assertEquals(listOf("01.m4b"), trackDir.list()!!.toList())
        assertEquals(hexSha256("0001.m4b\t${bytes.size}\t${hexSha256(bytes)}".toByteArray()), seen.all.single().hash)
    }

    @Test
    fun `an audiobook that cannot be unpacked has no fingerprint`() = runTest {
        val seen = Seen()

        val whole = storytellerZip("01.mp3" to "x".repeat(4096), "02.mp3" to "y".repeat(4096))
        files.downloadEbook(AUDIOBOOK_PATH, book, BookType.AUDIOBOOK, FakeNetworkClient(AUDIOBOOK_URL_PATH to whole.copyOf(whole.size / 2)), seen.sink)

        assertEquals(emptyList(), seen.all)
    }

    private fun playlist(): List<File> =
        trackDir.listFiles().orEmpty().filter { it.isFile }.sortedWith(compareBy(audioTrackFileOrder) { it.name })

    private fun playlistNames(): List<String> = playlist().map { it.name }

    private fun playlistContents(): List<String> = playlist().map { it.readText() }

    /** [failing] paths write half their body, then fail with [failure] (an error result, or thrown if it is a cancellation). */
    private class FakeNetworkClient(
        vararg bodies: Pair<String, ByteArray>,
        private val failing: Set<String> = emptySet(),
        private val failure: Exception = IOException("connection reset"),
        private val tapFlaw: TapFlaw = TapFlaw.None,
        private val backgroundHeaders: Map<String, String> = emptyMap(),
    ) : NetworkClient {
        private val bodies = bodies.toMap()

        enum class TapFlaw { None, Retried, DropsLastPiece }

        /** What a platform writer does: tell the tap the file starts, then show it every piece in order. */
        private fun File.writeShowing(body: ByteArray, tap: DownloadTap?) {
            writeBytes(body)
            if (tap == null) return
            if (tapFlaw == TapFlaw.Retried) {
                tap.begin()
                tap.write("an abandoned first attempt".toByteArray(), 26)
            }
            tap.begin()
            val pieces = body.toList().chunked(5).map { it.toByteArray() }
            (if (tapFlaw == TapFlaw.DropsLastPiece) pieces.dropLast(1) else pieces).forEach { tap.write(it, it.size) }
        }

        override suspend fun downloadRequest(path: String, queryBuilder: QueryParamsScope.() -> Unit): DownloadRequest =
            DownloadRequest(path, backgroundHeaders)

        override suspend fun downloadFileToPath(
            path: String,
            destinationPath: String,
            queryBuilder: QueryParamsScope.() -> Unit,
            headers: HeadersBuilder.() -> Unit,
        tap: retro99.network.api.DownloadTap?,
        ): AppResult<String> {
            val body = bodies.getValue(path)
            if (path in failing) {
                File(destinationPath).writeShowing(body.copyOf(body.size / 2), tap)
                if (failure is CancellationException) throw failure
                return Err(AppError.UnknownError(failure))
            }
            File(destinationPath).writeShowing(body, tap)
            return Ok(destinationPath)
        }

        override suspend fun downloadFileToPathWithProgress(
            path: String,
            destinationPath: String,
            onProgress: suspend (bytesDownloaded: Long, totalBytes: Long?) -> Unit,
            queryBuilder: QueryParamsScope.() -> Unit,
            headers: HeadersBuilder.() -> Unit,
        tap: retro99.network.api.DownloadTap?,
        ): AppResult<String> = downloadFileToPath(path, destinationPath, queryBuilder, headers, tap)

        override suspend fun <T> getWithTypeInfo(path: String, typeInfo: TypeInfo, queryBuilder: QueryParamsScope.() -> Unit, headers: HeadersBuilder.() -> Unit): AppResult<T> = error("unused")
        override suspend fun <T> postWithTypeInfo(path: String, typeInfo: TypeInfo, body: Any?, queryBuilder: QueryParamsScope.() -> Unit, headers: HeadersBuilder.() -> Unit): AppResult<T> = error("unused")
        override suspend fun <T> patchWithTypeInfo(path: String, typeInfo: TypeInfo, body: Any?, queryBuilder: QueryParamsScope.() -> Unit, headers: HeadersBuilder.() -> Unit): AppResult<T> = error("unused")
        override suspend fun <T> deleteWithTypeInfo(path: String, typeInfo: TypeInfo, body: Any?, queryBuilder: QueryParamsScope.() -> Unit, headers: HeadersBuilder.() -> Unit): AppResult<T> = error("unused")
        override suspend fun <T> postFormWithTypeInfo(path: String, typeInfo: TypeInfo, formData: Map<String, String>, queryBuilder: QueryParamsScope.() -> Unit, headers: HeadersBuilder.() -> Unit): AppResult<T> = error("unused")
        override suspend fun downloadFile(path: String, queryBuilder: QueryParamsScope.() -> Unit, headers: HeadersBuilder.() -> Unit): AppResult<ByteArray> = error("unused")
        override fun close() = Unit
    }

    private companion object {
        const val AUDIOBOOK_PATH = "/api/v2/books/book-1/files?format=audiobook"
        const val AUDIOBOOK_URL_PATH = "/api/v2/books/book-1/files"

        /**
         * A zip shaped like Storyteller's (yazl `addFile`, `compress: false`): STORED entries with
         * general-purpose bit 3, zero CRC and sizes in the local header, a data descriptor after the
         * data, the real values only in the central directory.
         */
        fun storytellerZip(vararg entries: Pair<String, String>): ByteArray {
            val out = ByteArrayOutputStream()
            val central = ByteArrayOutputStream()
            for ((name, text) in entries) {
                val nameBytes = name.toByteArray()
                val data = text.toByteArray()
                val crc = CRC32().apply { update(data) }.value.toInt()
                val offset = out.size()
                out.write(le(30) { putInt(0x04034b50); putShort(20); putShort(0x0808); putShort(0); putInt(0); putInt(0); putInt(0); putInt(0); putShort(nameBytes.size.toShort()); putShort(0) })
                out.write(nameBytes)
                out.write(data)
                out.write(le(16) { putInt(0x08074b50); putInt(crc); putInt(data.size); putInt(data.size) })
                central.write(le(46) {
                    putInt(0x02014b50); putShort(20); putShort(20); putShort(0x0808); putShort(0); putInt(0)
                    putInt(crc); putInt(data.size); putInt(data.size); putShort(nameBytes.size.toShort())
                    putShort(0); putShort(0); putShort(0); putShort(0); putInt(0); putInt(offset)
                })
                central.write(nameBytes)
            }
            val centralOffset = out.size()
            out.write(central.toByteArray())
            out.write(le(22) {
                putInt(0x06054b50); putShort(0); putShort(0); putShort(entries.size.toShort())
                putShort(entries.size.toShort()); putInt(central.size()); putInt(centralOffset); putShort(0)
            })
            return out.toByteArray()
        }

        private fun le(size: Int, fill: ByteBuffer.() -> Unit): ByteArray =
            ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN).apply(fill).array()
    }
}

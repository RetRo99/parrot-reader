package com.retro99.books.data

import com.github.michaelbull.result.get
import com.github.michaelbull.result.getError
import com.retro99.base.result.AppError
import com.retro99.base.result.AppResult
import com.retro99.books.domain.ImportRefusal
import com.retro99.books.domain.StagedBookProtected
import com.retro99.books.domain.StagedBookRefused
import com.retro99.epub.api.FileHead
import com.retro99.mobi.api.MobiConversion
import com.retro99.mobi.api.MobiConverter
import com.retro99.mobi.api.MobiFailure
import com.retro99.mobi.api.MobiFormat
import com.retro99.mobi.api.MobiLimits
import com.retro99.mobi.api.MobiMetadata
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MobiImportTest {
    private val checker = FakeEpubFileChecker()
    private val written = mutableMapOf<String, ByteArray>()
    private val converter = FakeMobiConverter()
    private val paths = mutableListOf<String>()
    private var fits: (Long) -> Boolean = { true }
    private var read: (String) -> ByteArray? = { byteArrayOf(1, 2, 3) }

    @AfterTest
    fun tearDown() = paths.forEach(TestFiles::delete)

    private fun header(type: String): ByteArray = ByteArray(60) + type.encodeToByteArray()

    private fun stage(name: String, bytes: ByteArray = byteArrayOf(1)) = TestFiles.write(name, bytes).also { paths += it }

    private suspend fun run(path: String, fileName: String? = "book.mobi"): AppResult<String> = stageMobiAsEpub(
        stagedPath = path,
        epubFileChecker = checker,
        converter = converter,
        fits = fits,
        read = read,
        write = { at, bytes -> written[at] = bytes },
        fileName = fileName,
    )

    private fun AppResult<String>.refusal() = assertIs<AppError.UnknownError>(getError()).throwable

    @Test
    fun `a file that is not of the family and not named so stays as it is`() = runTest {
        checker.head = FileHead("%PDF-1.7".encodeToByteArray(), null)
        val path = stage("a.tmp.pdf")
        assertEquals(path, run(path, "a.pdf").get())
        assertEquals(0, converter.inputs.size)
    }

    @Test
    fun `no head keeps the path as it is`() = runTest {
        val path = stage("a.tmp.epub")
        assertEquals(path, run(path, "a.epub").get())
    }

    @Test
    fun `a MOBI staged as an EPUB by content alone is converted to an epub next to it`() = runTest {
        checker.head = FileHead(header("BOOKMOBI"), null)
        val path = stage("a.tmp.epub")
        val staged = run(path, "no-name-hint").get()
        assertEquals("$path.epub", staged)
        assertContentEquals(FakeMobiConverter.EPUB, written[staged])
        assertContentEquals(byteArrayOf(1, 2, 3), converter.inputs.single())
    }

    @Test
    fun `conversions reserve device memory one at a time`() = runTest {
        checker.head = FileHead(header("BOOKMOBI"), null)
        val firstPath = stage("first.mobi")
        val secondPath = stage("second.mobi")
        val finish = CompletableDeferred<Unit>()
        var memoryChecks = 0
        fits = { memoryChecks++; true }
        converter.beforeConversion = { finish.await() }
        val first = async { run(firstPath) }
        val second = async { run(secondPath) }
        try {
            runCurrent()
            assertEquals(1, memoryChecks)
        } finally {
            finish.complete(Unit)
        }
        assertEquals("$firstPath.epub", first.await().get())
        assertEquals("$secondPath.epub", second.await().get())
        assertEquals(2, memoryChecks)
    }

    @Test
    fun `the picked file's hash is kept when its conversion takes its place`() = runTest {
        checker.head = FileHead(header("BOOKMOBI"), null)
        val bytes = byteArrayOf(9, 8, 7)
        val path = stage("a.tmp.mobi", bytes)
        val converted = run(path).get()!!
        assertEquals(sha256(bytes).toHexString(), originalHashWhenConverted(path, converted))
    }

    @Test
    fun `a file that was not converted has no separate picked file hash`() = runTest {
        val path = stage("a.tmp.epub")
        assertNull(originalHashWhenConverted(path, run(path, "a.epub").get()!!))
    }

    @Test
    fun `the EPUB of the same file is the same bytes each time`() = runTest {
        checker.head = FileHead(header("BOOKMOBI"), null)
        val path = stage("a.tmp.mobi")
        val first = written.getValue(run(path).get()!!)
        val second = written.getValue(run(path).get()!!)
        assertContentEquals(first, second)
    }

    @Test
    fun `each failure of the converter is its own refusal`() = runTest {
        checker.head = FileHead(header("BOOKMOBI"), null)
        val path = stage("a.tmp.mobi")
        suspend fun refusal(failure: MobiFailure): Throwable {
            converter.result = MobiConversion.Failed(failure, "detail")
            return run(path).refusal()
        }
        assertIs<StagedBookProtected>(refusal(MobiFailure.Drm))
        assertEquals(ImportRefusal.OtherKindleFormat, assertIs<StagedBookRefused>(refusal(MobiFailure.Unsupported)).reason)
        assertEquals(ImportRefusal.Damaged, assertIs<StagedBookRefused>(refusal(MobiFailure.Corrupt)).reason)
        assertEquals(ImportRefusal.Damaged, assertIs<StagedBookRefused>(refusal(MobiFailure.NotMobi)).reason)
        assertEquals(ImportRefusal.TooLarge, assertIs<StagedBookRefused>(refusal(MobiFailure.TooLarge)).reason)
        assertTrue(written.isEmpty())
    }

    @Test
    fun `a file named as the family without being it is damaged`() = runTest {
        checker.head = FileHead("just some text".encodeToByteArray(), null)
        val refusal = assertIs<StagedBookRefused>(run(stage("a.tmp.mobi"), "Book.AZW3").refusal())
        assertEquals(ImportRefusal.Damaged, refusal.reason)
    }

    @Test
    fun `a file over the input limit is refused without reading it`() = runTest {
        checker.head = FileHead(header("BOOKMOBI"), null)
        read = { error("read") }
        val path = stage("big.tmp.mobi", ByteArray(MobiLimits.MAX_INPUT_BYTES + 1))
        assertEquals(ImportRefusal.TooLarge, assertIs<StagedBookRefused>(run(path).refusal()).reason)
    }

    @Test
    fun `a file this device has no room for is refused without reading it`() = runTest {
        checker.head = FileHead(header("BOOKMOBI"), null)
        read = { error("read") }
        fits = { false }
        assertEquals(ImportRefusal.TooLarge, assertIs<StagedBookRefused>(run(stage("a.tmp.mobi")).refusal()).reason)
    }

    @Test
    fun `a read that ran out of memory is too large`() = runTest {
        checker.head = FileHead(header("BOOKMOBI"), null)
        read = { null }
        assertEquals(ImportRefusal.TooLarge, assertIs<StagedBookRefused>(run(stage("a.tmp.mobi")).refusal()).reason)
    }

    @Test
    fun `a cancelled conversion stays cancelled and writes nothing`() = runTest {
        checker.head = FileHead(header("BOOKMOBI"), null)
        converter.cancel = true
        assertFailsWith<CancellationException> { run(stage("a.tmp.mobi")) }
        assertTrue(written.isEmpty())
    }

    private val zipHead = byteArrayOf(0x50, 0x4B, 0x03, 0x04) + ByteArray(60)

    @Test
    fun `a valid EPUB named like a Kindle file is not refused`() = runTest {
        checker.head = FileHead(zipHead, listOf("META-INF/container.xml", "OEBPS/content.opf"))
        val path = stage("a.tmp.mobi")
        assertEquals(path, run(path, "Book.AZW3").get())
        assertEquals(0, converter.inputs.size)
    }

    @Test
    fun `a PDF named like a Kindle file is not refused`() = runTest {
        checker.head = FileHead("%PDF-1.7".encodeToByteArray(), null)
        val path = stage("a.tmp.mobi")
        assertEquals(path, run(path, "book.prc").get())
    }

    @Test
    fun `a comic named like a Kindle file is not refused`() = runTest {
        checker.head = FileHead(zipHead, listOf("1.jpg", "2.jpg", "3.png"))
        val path = stage("a.tmp.mobi")
        assertEquals(path, run(path, "book.azw").get())
    }

    @Test
    fun `a text file named txt is converted with its picked name`() = runTest {
        checker.head = FileHead("Chapter 1\nIt was a dark night.".encodeToByteArray(), null)
        val path = stage("a.tmp.txt")
        val epub = run(path, "My Story.txt").get()!!
        assertEquals(convertedEpubPath(path), epub)
        assertEquals(listOf<String?>("My Story.txt"), converter.names)
        assertContentEquals(FakeMobiConverter.EPUB, written[epub])
    }

    @Test
    fun `each new document name is converted though the staged name says epub`() = runTest {
        checker.head = FileHead("<html><body>x</body></html>".encodeToByteArray(), null)
        for (name in listOf("a.fb2", "a.fb2.zip", "a.FBZ", "a.html", "a.HTM", "a.xhtml", "a.docx", "a.txt")) {
            converter.names.clear()
            assertEquals(1, run(stage("b.tmp.epub"), name).let { converter.names.size }, name)
        }
    }

    @Test
    fun `an FB2 in a ZIP is converted and a ZIP of pictures named zip stays a comic`() = runTest {
        checker.head = FileHead(zipHead, listOf("book.fb2"))
        val fb2 = stage("a.tmp.zip")
        assertEquals(convertedEpubPath(fb2), run(fb2, "book.fb2.zip").get())
        checker.head = FileHead(zipHead, listOf("1.jpg", "2.jpg"))
        val comic = stage("c.tmp.zip")
        assertEquals(comic, run(comic, "comic.zip").get())
    }

    @Test
    fun `a ZIP with no book Parrot can read says so on the phone and on the web`() = runTest {
        checker.head = FileHead(zipHead, listOf("notes.pdf", "data.csv"))
        converter.result = MobiConversion.Failed(MobiFailure.NoBookInZip, "detail")
        val zip = stage("n.tmp.zip")
        assertEquals(ImportRefusal.ZipHasNoBook, assertIs<StagedBookRefused>(run(zip, "stuff.zip").refusal()).reason)
        web.reply = KindleReply(null, "NoBookInZip")
        assertEquals(ImportRefusal.ZipHasNoBook, assertFailsWith<StagedBookRefused> { webEpub(zipHead, "stuff.zip") }.reason)
    }

    @Test
    fun `a Word file with many pictures is not taken for a comic`() = runTest {
        checker.head = FileHead(zipHead, listOf("word/document.xml", "word/media/1.png", "word/media/2.png", "word/media/3.png", "word/media/4.png"))
        val path = stage("a.tmp.docx")
        assertEquals(convertedEpubPath(path), run(path, "a.docx").get())
    }

    @Test
    fun `a document the converter does not know is damaged`() = runTest {
        checker.head = FileHead("random bytes".encodeToByteArray(), null)
        converter.result = MobiConversion.Failed(MobiFailure.NotMobi, "x")
        assertEquals(ImportRefusal.Damaged, assertIs<StagedBookRefused>(run(stage("a.tmp.txt"), "a.txt").refusal()).reason)
        assertTrue(written.isEmpty())
    }

    @Test
    fun `a file that no format recognises is damaged whatever its name`() = runTest {
        checker.head = FileHead("random bytes".encodeToByteArray(), null)
        val refusal = assertIs<StagedBookRefused>(run(stage("a.tmp.bin"), "some-data.bin").refusal())
        assertEquals(ImportRefusal.Damaged, refusal.reason)
    }

    // The Samsung's 256 MB heap showed 218 MiB free at rest (logcat, 2026-11-03).
    private val samsungFree = 218L * 1024 * 1024

    @Test
    fun `a 9 MB book that converted on the Samsung still has room there`() {
        assertTrue(mobiHasRoom(samsungFree, 9_490_111))
    }

    @Test
    fun `a 29 MB book that ran out of memory on the Samsung has no room there`() {
        assertFalse(mobiHasRoom(samsungFree, 29_417_866))
    }

    @Test
    fun `the room needed is 20 times the input`() {
        assertTrue(mobiHasRoom(20_000, 1_000))
        assertFalse(mobiHasRoom(19_999, 1_000))
    }

    private val web = FakeWebWorker()

    private suspend fun webEpub(head: ByteArray, name: String) =
        epubFor(head, name, file = "the file", convert = web::convert, abort = { web.aborted = true })

    @Test
    fun `on the web an EPUB or PDF or comic with a Kindle name goes on as it is`() = runTest {
        for (head in listOf(zipHead, "%PDF-1.7".encodeToByteArray())) {
            assertEquals("the file", webEpub(head, "book.mobi"))
        }
        assertEquals(0, web.converts)
    }

    @Test
    fun `on the web a file no format recognises with a Kindle name is damaged`() = runTest {
        val refusal = assertFailsWith<StagedBookRefused> { webEpub("just text".encodeToByteArray(), "a.azw3") }
        assertEquals(ImportRefusal.Damaged, refusal.reason)
    }

    @Test
    fun `on the web a document file gives the worker's EPUB`() = runTest {
        web.reply = KindleReply("the epub", null)
        for (name in listOf("a.fb2", "a.txt", "a.HTML", "a.docx", "a.fb2.zip")) assertEquals("the epub", webEpub("just text".encodeToByteArray(), name), name)
        assertEquals(5, web.converts)
    }

    @Test
    fun `on the web a ZIP or PDF the worker does not know goes on as it is`() = runTest {
        web.reply = KindleReply(null, "NotMobi")
        assertEquals("the file", webEpub(zipHead, "comic.zip"))
        assertEquals("the file", webEpub(zipHead, "book.txt"))
        assertEquals(2, web.converts)
        // A PDF is never sent to the worker.
        assertEquals("the file", webEpub("%PDF-1.7".encodeToByteArray(), "book.zip"))
        assertEquals(2, web.converts)
    }

    @Test
    fun `on the web a text file the worker refuses is damaged`() = runTest {
        web.reply = KindleReply(null, "Corrupt")
        assertEquals(ImportRefusal.Damaged, assertFailsWith<StagedBookRefused> { webEpub("\u0000\u0001".encodeToByteArray(), "a.txt") }.reason)
        web.reply = KindleReply(null, "NotMobi")
        assertEquals(ImportRefusal.Damaged, assertFailsWith<StagedBookRefused> { webEpub("hello".encodeToByteArray(), "a.docx") }.reason)
    }

    @Test
    fun `on the web a Kindle file gives the worker's EPUB`() = runTest {
        web.reply = KindleReply("the epub", null)
        assertEquals("the epub", webEpub(header("BOOKMOBI"), "a.mobi"))
        assertFalse(web.aborted)
    }

    @Test
    fun `on the web a cancelled conversion aborts the worker`() = runTest {
        web.cancel = true
        assertFailsWith<CancellationException> { webEpub(header("BOOKMOBI"), "a.mobi") }
        assertTrue(web.aborted)
    }

    @Test
    fun `on the web each worker failure is its own refusal`() = runTest {
        suspend fun failed(name: String?): Throwable {
            web.reply = KindleReply(null, name)
            return assertFailsWith<Throwable> { webEpub(header("BOOKMOBI"), "a.mobi") }
        }
        assertIs<StagedBookProtected>(failed("Drm"))
        assertEquals(ImportRefusal.TooLarge, assertIs<StagedBookRefused>(failed("TooLarge")).reason)
        assertEquals(ImportRefusal.ConverterFailed, assertIs<StagedBookRefused>(failed("WorkerFailed")).reason)
        assertEquals(ImportRefusal.ConverterFailed, assertIs<StagedBookRefused>(failed("TimedOut")).reason)
        assertEquals(ImportRefusal.ConverterFailed, assertIs<StagedBookRefused>(failed(null)).reason)
    }
}

internal class FakeWebWorker {
    var reply = KindleReply<String>(null, null)
    var cancel = false
    var aborted = false
    var converts = 0

    suspend fun convert(): KindleReply<String> {
        converts++
        if (cancel) throw CancellationException("cancelled")
        return reply
    }
}

internal class FakeMobiConverter : MobiConverter {
    val inputs = mutableListOf<ByteArray>()
    val names = mutableListOf<String?>()
    var cancel = false
    var beforeConversion: suspend () -> Unit = {}
    var result: MobiConversion = MobiConversion.Converted(
        EPUB,
        MobiMetadata("urn:mobi:1", "Title", emptyList(), "en", null, null, emptyList(), null, null, MobiFormat.Mobi6, false),
    )

    override suspend fun convert(input: ByteArray, fileName: String?): MobiConversion {
        if (cancel) throw CancellationException("cancelled")
        inputs += input
        names += fileName
        beforeConversion()
        return result
    }

    companion object {
        val EPUB = "converted epub".encodeToByteArray()
    }
}

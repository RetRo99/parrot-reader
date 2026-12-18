package com.retro99.books.data

import android.content.Context
import android.content.ContextWrapper
import com.github.michaelbull.result.get
import com.github.michaelbull.result.getError
import com.retro99.analytics.api.Analytics
import com.retro99.analytics.api.AnalyticsEvent
import com.retro99.analytics.api.DiagnosticContext
import com.retro99.base.book.BookFingerprintId
import com.retro99.base.result.AppError
import com.retro99.books.domain.StagedBookProtected
import com.retro99.epub.api.EpubFileCheck
import com.retro99.epub.api.FileHead
import com.retro99.mobi.api.MobiConversion
import com.retro99.mobi.api.MobiConverter
import com.retro99.books.domain.ImportRefusal
import com.retro99.books.domain.StagedBookRefused
import com.retro99.mobi.api.MobiFailure
import com.retro99.books.data.source.LibraryLocalDataSource
import com.retro99.books.data.transfer.AndroidBookFileTransferFileStore
import kotlinx.coroutines.test.runTest
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The Android picker import on real files, below `PlatformFile`: FileKit's class is Java 21
 * bytecode and host tests run on the project's JDK 17, so the picked file is copied by the
 * test instead.
 */
class AndroidFileImportManagerTest {

    private val root: File = Files.createTempDirectory("android-picker").toFile()
    private val cacheDir = File(root, "cache").apply { mkdirs() }
    private val filesDir = File(root, "files").apply { mkdirs() }
    private val pickedDir = File(root, "picked").apply { mkdirs() }
    private val context: Context = TestContext(cacheDir, filesDir)

    private val deviceFiles = FakeDeviceFilesDatabase()
    private val libraryBooks = FakeLibraryBooksDatabase(deviceFiles = deviceFiles)
    private val metadataExtractor = FakeEpubMetadataExtractor()
    private val epubFileChecker = FakeEpubFileChecker()
    private val analytics = RecordingAnalytics()
    private val classUnderTest = AndroidFileImportManager(
        context = context,
        metadataExtractor = metadataExtractor,
        epubFileChecker = epubFileChecker,
        libraryLocalSource = LibraryLocalDataSource(
            libraryBooksDatabase = libraryBooks,
            deviceFilesDatabase = deviceFiles,
            cloudFilesDatabase = InMemoryCloudFilesDatabase(),
            databaseExecutor = DirectDatabaseExecutor,
            fileStore = AndroidBookFileTransferFileStore(context),
            importJournal = FakeLibraryImportJournal(),
            audioTracksDatabase = InMemoryAudioTracks(),
            bookIdOwner = TestBookIdOwner,
        ),
        analytics = analytics,
    )

    @AfterTest
    fun tearDown() {
        root.deleteRecursively()
    }

    @Test
    fun `a picked file is copied into the library store and the picked file is left alone`() = runTest {
        // Given
        val bytes = "picked epub bytes".encodeToByteArray()
        val picked = pick("book.epub", bytes)
        metadataExtractor.metadata = testEpubMetadata(title = "Dune", coverBytes = byteArrayOf(4, 5))

        // When
        val imported = assertNotNull(import(picked).get())

        // Then
        assertEquals("ebook", imported.mediaType)
        val deviceFile = deviceFiles.files.value.single()
        assertEquals(imported.libraryBookId, deviceFile.libraryBookId)
        assertEquals("import", deviceFile.origin)
        assertEquals(sha256(bytes).toHexString(), deviceFile.contentHash)
        assertEquals(CONTENT_HASH_ALGORITHM, deviceFile.contentHashAlgorithm)
        assertEquals(bytes.size.toLong(), deviceFile.fileSize)
        val libraryFile = File(filesDir, "library/${imported.libraryBookId}_ebook.epub")
        assertEquals(libraryFile.absolutePath, deviceFile.filePath)
        assertContentEquals(bytes, libraryFile.readBytes())
        assertContentEquals(bytes, picked.readBytes())
        assertEquals("Dune", libraryBooks.getLibraryBookById(imported.libraryBookId)?.title)
        assertEquals(1, libraryBooks.outbox.size)
        assertTrue(cacheDir.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun `metadata is read from a staged copy in the cache that ends in tmp epub`() = runTest {
        // When
        import(pick("book.epub", "bytes".encodeToByteArray()))

        // Then
        val stagedPath = metadataExtractor.requestedPaths.single()
        assertEquals(cacheDir.absolutePath, File(stagedPath).parentFile?.absolutePath)
        assertTrue(stagedPath.endsWith(".tmp.epub"), stagedPath)
    }

    @Test
    fun `a picked MOBI is stored as the EPUB it converts to and nothing stays in the cache`() = runTest {
        // Given
        val mobi = ByteArray(68).also { "BOOKMOBI".encodeToByteArray().copyInto(it, 60) }
        epubFileChecker.headOf = { path -> FileHead(mobi, null).takeUnless { path.endsWith(".epub.epub") } }
        classUnderTest.mobiConverter = FakeMobiConverter()

        // When
        val imported = assertNotNull(import(pick("book.mobi", mobi)).get())

        // Then
        val stagedPath = metadataExtractor.requestedPaths.single()
        assertTrue(stagedPath.endsWith(".epub"), stagedPath)
        val libraryFile = File(filesDir, "library/${imported.libraryBookId}_ebook.epub")
        assertContentEquals(FakeMobiConverter.EPUB, libraryFile.readBytes())
        assertEquals(sha256(FakeMobiConverter.EPUB).toHexString(), deviceFiles.files.value.single().contentHash)
        assertTrue(cacheDir.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun `a picked MOBI is named by its own bytes and an EPUB by its own`() = runTest {
        // Given
        val mobi = ByteArray(68).also { "BOOKMOBI".encodeToByteArray().copyInto(it, 60) }
        epubFileChecker.headOf = { path -> FileHead(mobi, null).takeUnless { path.endsWith(".epub.epub") } }
        classUnderTest.mobiConverter = FakeMobiConverter()

        // When
        val imported = assertNotNull(import(pick("book.mobi", mobi)).get())

        // Then: the stored EPUB keeps its own hash on its file, the book is named by the picked file
        val book = assertNotNull(libraryBooks.getLibraryBookById(imported.libraryBookId))
        val pickedHash = sha256(mobi).toHexString()
        assertEquals(pickedHash, book.sourceContentHash)
        assertEquals(sha256(FakeMobiConverter.EPUB).toHexString(), deviceFiles.files.value.single().contentHash)
        assertEquals(
            BookFingerprintId.bookIdFor(TestBookIdOwner.namespace(), CONTENT_HASH_ALGORITHM, pickedHash),
            imported.libraryBookId,
        )
    }

    @Test
    fun `a picked EPUB is named by its own bytes`() = runTest {
        // Given
        val bytes = "an epub".encodeToByteArray()

        // When
        val imported = assertNotNull(import(pick("book.epub", bytes)).get())

        // Then
        assertEquals(
            BookFingerprintId.bookIdFor(TestBookIdOwner.namespace(), CONTENT_HASH_ALGORITHM, sha256(bytes).toHexString()),
            imported.libraryBookId,
        )
    }

    @Test
    fun `the same MOBI picked twice is one book`() = runTest {
        // Given
        val mobi = ByteArray(68).also { "BOOKMOBI".encodeToByteArray().copyInto(it, 60) }
        epubFileChecker.headOf = { path -> FileHead(mobi, null).takeUnless { path.endsWith(".epub.epub") } }
        classUnderTest.mobiConverter = FakeMobiConverter()

        // When
        val first = assertNotNull(import(pick("a.mobi", mobi)).get())
        val second = import(pick("b.mobi", mobi)).get()

        // Then
        // The same book, now reported as already on the shelf (the pickers tell the reader).
        assertEquals(first.copy(alreadyOnShelf = true), second)
        assertEquals(1, libraryBooks.books.value.size)
    }

    @Test
    fun `a refused MOBI leaves no book and nothing in the cache`() = runTest {
        // Given
        val mobi = ByteArray(68).also { "BOOKMOBI".encodeToByteArray().copyInto(it, 60) }
        epubFileChecker.head = FileHead(mobi, null)
        classUnderTest.mobiConverter = FakeMobiConverter().apply { result = MobiConversion.Failed(MobiFailure.Drm, "x") }

        // When
        val error = import(pick("a.mobi", mobi)).getError()

        // Then
        // A DRM MOBI is DRM, not a password (only a locked PDF says password).
        assertEquals(false, assertIs<StagedBookProtected>(assertIs<AppError.UnknownError>(error).throwable).passwordProtected)
        assertTrue(libraryBooks.books.value.isEmpty())
        assertTrue(cacheDir.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun `a valid EPUB named like a Kindle file is imported`() = runTest {
        // Given
        epubFileChecker.head = FileHead(byteArrayOf(0x50, 0x4B, 0x03, 0x04) + ByteArray(60), listOf("META-INF/container.xml"))
        val picked = pick("book.mobi", "epub bytes".encodeToByteArray())

        // When
        val result = classUnderTest.importCopy("mobi", "book.mobi") { picked.copyTo(it, overwrite = true) }

        // Then
        assertNotNull(result.get(), result.getError().toString())
        assertTrue(cacheDir.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun `a random bin file is refused as damaged and nothing stays`() = runTest {
        // Given
        epubFileChecker.head = FileHead("random bytes".encodeToByteArray(), null)
        val picked = pick("some-data.bin", "random bytes".encodeToByteArray())

        // When
        val error = classUnderTest.importCopy("bin", "some-data.bin") { picked.copyTo(it, overwrite = true) }.getError()

        // Then
        val refusal = assertIs<StagedBookRefused>(assertIs<AppError.UnknownError>(error).throwable)
        assertEquals(ImportRefusal.Damaged, refusal.reason)
        assertNoLibraryData()
    }

    @Test
    fun `a converted EPUB that cannot be written leaves nothing in the cache`() = runTest {
        // Given
        val mobi = ByteArray(68).also { "BOOKMOBI".encodeToByteArray().copyInto(it, 60) }
        epubFileChecker.headOf = { path -> FileHead(mobi, null).takeUnless { path.endsWith(".epub.epub") } }
        val inner = FakeMobiConverter()
        // A folder where the EPUB is to go: writing it fails.
        classUnderTest.mobiConverter = object : MobiConverter {
            override suspend fun convert(input: ByteArray, fileName: String?): MobiConversion {
                cacheDir.listFiles().orEmpty().forEach { File(it.path + ".epub").mkdir() }
                return inner.convert(input)
            }
        }

        // When
        val result = import(pick("a.mobi", mobi))

        // Then
        assertNotNull(result.getError())
        assertNoLibraryData()
    }

    @Test
    fun `a file with media overlays is imported as a read-aloud`() = runTest {
        // Given
        metadataExtractor.metadata = testEpubMetadata(hasMediaOverlays = true)

        // When
        val imported = assertNotNull(import(pick("read-aloud.epub", "overlay".encodeToByteArray())).get())

        // Then
        assertEquals("readaloud", imported.mediaType)
        assertTrue(File(filesDir, "library/${imported.libraryBookId}_readaloud.epub").exists())
    }

    @Test
    fun `picking the same bytes twice returns the same book and stores one file`() = runTest {
        // Given
        val bytes = "same bytes".encodeToByteArray()
        val first = assertNotNull(import(pick("a.epub", bytes)).get())

        // When
        val second = import(pick("b.epub", bytes)).get()

        // Then
        // The same book, now reported as already on the shelf (the pickers tell the reader).
        assertEquals(first.copy(alreadyOnShelf = true), second)
        assertEquals(1, libraryBooks.books.value.size)
        assertEquals(1, libraryBooks.outbox.size)
        assertEquals(1, File(filesDir, "library").listFiles().orEmpty().size)
        assertTrue(cacheDir.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun `a file the metadata reader rejects leaves no rows and no files`() = runTest {
        // Given
        val picked = pick("not-a-book.epub", "plain text".encodeToByteArray())
        metadataExtractor.failure = AppError.UnknownError(Throwable("Failed to open EPUB"))

        // When
        val result = import(picked)

        // Then
        assertNull(result.get())
        assertNoLibraryData()
        assertTrue(picked.exists())
        assertTrue(analytics.exceptions.isEmpty())
    }

    @Test
    fun `a protected EPUB leaves no library row or staged copy`() = runTest {
        epubFileChecker.result = EpubFileCheck.Protected
        val picked = pick("protected.epub", "protected bytes".encodeToByteArray())

        val result = import(picked)

        assertNull(result.get())
        assertNoLibraryData()
        assertTrue(picked.exists())
        assertTrue(metadataExtractor.requestedPaths.isEmpty())
    }

    @Test
    fun `an empty file is rejected before metadata is read and leaves no rows and no files`() = runTest {
        // When
        val result = import(pick("empty.epub", byteArrayOf()))

        // Then
        assertNull(result.get())
        assertTrue(metadataExtractor.requestedPaths.isEmpty())
        assertNoLibraryData()
    }

    @Test
    fun `a picked file that cannot be read is reported and leaves no rows and no files`() = runTest {
        // When
        val result = import(File(pickedDir, "missing.epub"))

        // Then
        assertNull(result.get())
        assertNoLibraryData()
        assertEquals(listOf<String?>("import_epub"), analytics.exceptions)
    }

    @Test
    fun `a picked file that is gone is told as not readable and not reported`() = runTest {
        // When: the way a content or file URI that is gone opens
        val result = classUnderTest.importCopy { stagedFile ->
            copyPickedStream(FileInputStream(File(pickedDir, "missing.epub")), stagedFile)
        }

        // Then
        assertNull(result.get())
        assertNoLibraryData()
        assertEquals(ImportRefusal.NotReadable, ((result.getError() as AppError.UnknownError).throwable as StagedBookRefused).reason)
        assertTrue(analytics.exceptions.isEmpty())
    }

    @Test
    fun `a picked file the app may no longer read is told as not readable and not reported`() = runTest {
        // When: a revoked URI permission
        val result = classUnderTest.importCopy { throw SecurityException("Permission Denial") }

        // Then
        assertEquals(ImportRefusal.NotReadable, ((result.getError() as AppError.UnknownError).throwable as StagedBookRefused).reason)
        assertNoLibraryData()
        assertTrue(analytics.exceptions.isEmpty())
    }

    @Test
    fun `a picked file that fails with another IOException is still reported once`() = runTest {
        // When
        val result = classUnderTest.importCopy { throw IOException("read failed: EIO") }

        // Then
        assertNull(result.get())
        assertNoLibraryData()
        assertEquals(listOf<String?>("import_epub"), analytics.exceptions)
    }

    @Test
    fun `the errnos of a file that is gone or refused are not reported and the others are`() {
        // FileKit's source() ends in an ErrnoException; the host stub of it cannot be built, so the code is read through a stand-in.
        class Errno(val code: Int) : Exception("errno $code")
        val errnoOf = { error: Throwable -> (error as? Errno)?.code }
        // ENOENT, EACCES, EPERM, ENXIO, ENODEV, ESTALE
        for (code in listOf(2, 13, 1, 6, 19, 116)) assertTrue(Errno(code).isPickedFileGone(errnoOf), "errno $code")
        // EIO, ENOSPC, EMFILE
        for (code in listOf(5, 28, 24)) assertFalse(Errno(code).isPickedFileGone(errnoOf), "errno $code")
        assertTrue(IOException("outer", Errno(2)).isPickedFileGone(errnoOf), "the cause counts")
    }

    @Test
    fun `a big picked file goes to disk as it is read and is never held whole`() = runTest {
        // Given: 8 MB handed out in chunks; each read checks that what came before is already on disk
        val size = 8 * 1024 * 1024
        var staged: File? = null
        var delivered = 0L
        val digest = Sha256Digest()
        val picked = object : InputStream() {
            override fun read(): Int = error("single-byte reads are not expected")
            override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                assertEquals(delivered, staged!!.length(), "the copy holds bytes back instead of writing them")
                if (delivered == size.toLong()) return -1
                val count = minOf(length.toLong(), size - delivered).toInt()
                for (i in 0 until count) buffer[offset + i] = ((delivered + i) % 251).toByte()
                digest.update(buffer, offset, count)
                delivered += count
                return count
            }
        }

        // When
        val imported = classUnderTest.importCopy { stagedFile ->
            staged = stagedFile
            copyPickedStream(picked, stagedFile)
        }.get()

        // Then
        assertNotNull(imported)
        val deviceFile = deviceFiles.files.value.single()
        assertEquals(size.toLong(), deviceFile.fileSize)
        assertEquals(digest.digest().toHexString(), deviceFile.contentHash)
        assertTrue(cacheDir.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun `a picked file that fails mid-copy leaves no rows and no files`() = runTest {
        // Given
        val picked = object : InputStream() {
            var reads = 0
            override fun read(): Int = error("single-byte reads are not expected")
            override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                if (++reads > 3) throw IOException("picked file went away")
                return length
            }
        }

        // When
        val result = classUnderTest.importCopy { stagedFile -> copyPickedStream(picked, stagedFile) }

        // Then
        assertNull(result.get())
        assertNoLibraryData()
        assertEquals(listOf<String?>("import_epub"), analytics.exceptions)
    }

    @Test
    fun `an extension-less file is staged with the extension its content names`() = runTest {
        // Given
        epubFileChecker.head = com.retro99.epub.api.FileHead("%PDF-1.7".encodeToByteArray(), null)

        // When
        classUnderTest.importCopy(extension = "", fileName = "book") { stagedFile -> stagedFile.writeBytes(byteArrayOf(1)) }

        // Then
        assertEquals("pdf", File(metadataExtractor.requestedPaths.single()).extension)
        assertTrue(cacheDir.listFiles().orEmpty().none { it.name.contains(".tmp.") })
    }

    @Test
    fun `a named file keeps its own extension whatever its content says`() = runTest {
        // Given
        epubFileChecker.head = com.retro99.epub.api.FileHead("%PDF-1.7".encodeToByteArray(), null)
        var staged: File? = null

        // When
        classUnderTest.importCopy(extension = "epub", fileName = "a.epub") { stagedFile ->
            staged = stagedFile
            stagedFile.writeBytes(byteArrayOf(1))
        }

        // Then
        assertEquals("epub", staged!!.extension)
        assertEquals("epub", File(metadataExtractor.requestedPaths.single()).extension)
    }

    @Test
    fun `bytes held in memory import like a picked file named after them`() = runTest {
        // Given
        val bytes = "starter epub bytes".encodeToByteArray()
        metadataExtractor.metadata = testEpubMetadata(title = "Frankenstein")

        // When
        val imported = assertNotNull(classUnderTest.importEpubBytes("frankenstein.epub", bytes).get())

        // Then
        val deviceFile = deviceFiles.files.value.single()
        assertEquals("import", deviceFile.origin)
        assertContentEquals(bytes, File(deviceFile.filePath).readBytes())
        assertEquals("Frankenstein", libraryBooks.getLibraryBookById(imported.libraryBookId)?.title)
        assertEquals("epub", File(metadataExtractor.requestedPaths.single()).extension)
        assertTrue(cacheDir.listFiles().orEmpty().isEmpty())
    }

    private suspend fun import(picked: File) =
        classUnderTest.importCopy { stagedFile -> picked.copyTo(stagedFile, overwrite = true) }

    private fun assertNoLibraryData() {
        assertTrue(libraryBooks.books.value.isEmpty())
        assertTrue(deviceFiles.files.value.isEmpty())
        assertTrue(libraryBooks.outbox.isEmpty())
        assertTrue(cacheDir.listFiles().orEmpty().isEmpty())
        assertTrue(File(filesDir, "library").listFiles().orEmpty().isEmpty())
        assertTrue(File(filesDir, "imported_covers").listFiles().orEmpty().isEmpty())
    }

    private fun pick(name: String, bytes: ByteArray): File =
        File(pickedDir, name).apply { writeBytes(bytes) }

    private class TestContext(
        private val cache: File,
        private val files: File,
    ) : ContextWrapper(null) {
        override fun getCacheDir(): File = cache
        override fun getFilesDir(): File = files
    }

    private class RecordingAnalytics : Analytics {
        val exceptions = mutableListOf<String?>()
        override fun logEvent(event: AnalyticsEvent) = Unit
        override fun logException(throwable: Throwable, message: String?) {
            exceptions += message
        }
        override fun logException(throwable: Throwable, context: DiagnosticContext) {
            exceptions += context.operation
        }
        override fun setUserId(userId: String?) = Unit
    }
}

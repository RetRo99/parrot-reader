package com.retro99.books.data

import com.github.michaelbull.result.getError
import com.retro99.base.result.AppError
import com.retro99.books.data.source.LibraryLocalDataSource
import com.retro99.books.data.transfer.IosBookFileTransferFileStore
import com.retro99.books.domain.ImportRefusal
import com.retro99.books.domain.StagedBookRefused
import com.retro99.epub.api.FileHead
import com.retro99.mobi.api.MobiConversion
import com.retro99.mobi.api.MobiConverter
import kotlinx.coroutines.test.runTest
import platform.Foundation.NSFileManager
import platform.Foundation.NSTemporaryDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** The iPhone's Kindle import: its refusals, and that every failure leaves nothing in the temporary directory. */
@OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)
class IosMobiImportTest {
    private val deviceFiles = FakeDeviceFilesDatabase()
    private val libraryBooks = FakeLibraryBooksDatabase(deviceFiles = deviceFiles)
    private val checker = FakeEpubFileChecker()
    private val manager = IosFileImportManager(
        metadataExtractor = FakeEpubMetadataExtractor(),
        epubFileChecker = checker,
        libraryLocalSource = LibraryLocalDataSource(
            libraryBooksDatabase = libraryBooks,
            deviceFilesDatabase = deviceFiles,
            cloudFilesDatabase = InMemoryCloudFilesDatabase(),
            databaseExecutor = DirectDatabaseExecutor,
            fileStore = IosBookFileTransferFileStore(),
            importJournal = FakeLibraryImportJournal(),
            audioTracksDatabase = InMemoryAudioTracks(),
            bookIdOwner = TestBookIdOwner,
        ),
    )
    private val mobi = ByteArray(68).also { "BOOKMOBI".encodeToByteArray().copyInto(it, 60) }

    private fun staged(): List<String> =
        (NSFileManager.defaultManager.contentsOfDirectoryAtPath(NSTemporaryDirectory(), error = null) ?: emptyList<Any?>())
            .map { it.toString() }.filter { ".tmp." in it }

    private fun refusal(error: AppError?) = assertIs<StagedBookRefused>(assertIs<AppError.UnknownError>(error).throwable).reason

    @Test
    fun `a random bin file is refused as damaged and nothing stays`() = runTest {
        checker.head = FileHead("random bytes".encodeToByteArray(), null)
        val error = manager.importEpubBytes("some-data.bin", "random bytes".encodeToByteArray()).getError()
        assertEquals(ImportRefusal.Damaged, refusal(error))
        assertTrue(staged().isEmpty(), staged().toString())
    }

    @Test
    fun `a book with no room in memory is refused as too large and nothing stays`() = runTest {
        checker.head = FileHead(mobi, null)
        manager.availableMemory = { 0L }
        assertEquals(ImportRefusal.TooLarge, refusal(manager.importEpubBytes("a.mobi", mobi).getError()))
        assertTrue(staged().isEmpty(), staged().toString())
    }

    @Test
    fun `a converted EPUB that cannot be written leaves nothing in the temporary directory`() = runTest {
        checker.headOf = { path -> FileHead(mobi, null).takeUnless { path.endsWith(".epub.epub") } }
        manager.availableMemory = { Long.MAX_VALUE }
        val inner = FakeMobiConverter()
        // A folder where the EPUB is to go: writing it fails.
        manager.mobiConverter = object : MobiConverter {
            override suspend fun convert(input: ByteArray, fileName: String?): MobiConversion {
                staged().forEach { NSFileManager.defaultManager.createDirectoryAtPath(NSTemporaryDirectory() + it + ".epub", true, null, null) }
                return inner.convert(input)
            }
        }
        assertTrue(manager.importEpubBytes("a.mobi", mobi).getError() != null)
        assertTrue(staged().isEmpty(), staged().toString())
    }

    @Test
    fun `the device tells how much memory is left`() {
        assertTrue(platform.posix.dlsym(platform.posix.RTLD_DEFAULT, "os_proc_available_memory") != null, "symbol")
        assertTrue(manager.availableMemory() > 0L, manager.availableMemory().toString())
    }
}

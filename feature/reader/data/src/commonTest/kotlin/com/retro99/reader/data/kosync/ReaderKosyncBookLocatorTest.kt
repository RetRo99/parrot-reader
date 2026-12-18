package com.retro99.reader.data.kosync

import com.retro99.base.result.AppResult
import com.retro99.base.result.CompletableResult
import com.retro99.books.data.KosyncFileIds
import com.retro99.books.domain.model.BookType
import com.retro99.database.api.books.BookLengthDatabase
import com.retro99.database.api.books.BookLengthEntity
import com.retro99.database.api.library.DeviceFileEntity
import com.retro99.database.api.library.DeviceFilesDatabase
import com.retro99.reader.data.model.CustomReaderFontLocalModel
import com.retro99.reader.data.model.PositionLocalModel
import com.retro99.reader.data.model.ReaderSettingsLocalModel
import com.retro99.reader.data.source.ReaderLocalSource
import com.retro99.reader.domain.model.CurrentlyReadingDomainModel
import com.retro99.epub.api.EpubFileCheck
import com.retro99.epub.api.EpubFileChecker
import com.retro99.server.kosync.KosyncFormat
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

private fun file(uuid: String, path: String, mediaType: String = "ebook", kind: String? = null) = DeviceFileEntity(
    libraryBookId = uuid, mediaType = mediaType, filePath = path, fileSize = 1L, contentHash = null, contentHashAlgorithm = null,
    origin = DeviceFileEntity.ORIGIN_IMPORT, addedAt = "2026-11-12T10:00:00Z", kind = kind,
)

private class Files(private val files: List<DeviceFileEntity>) : DeviceFilesDatabase {
    override fun observeAllDeviceFiles(): Flow<List<DeviceFileEntity>> = emptyFlow()
    override suspend fun getDeviceFiles(libraryBookId: String) = files.filter { it.libraryBookId == libraryBookId }
    override suspend fun getDeviceFile(libraryBookId: String, mediaType: String) = getDeviceFiles(libraryBookId).firstOrNull { it.mediaType == mediaType }
    override suspend fun findByContentHash(algorithm: String, hash: String): DeviceFileEntity? = null
    override suspend fun upsertDeviceFile(file: DeviceFileEntity) = Unit
    override suspend fun deleteDeviceFile(libraryBookId: String, mediaType: String) = Unit
    override suspend fun setOriginForBook(libraryBookId: String, origin: String) = Unit
}

private class Lengths(private val pages: Map<String, Int>) : BookLengthDatabase {
    override fun observeAll(): Flow<List<BookLengthEntity>> = MutableStateFlow(pages.map { (uuid, count) -> BookLengthEntity(uuid, null, 0L, count, 0L) })
    override suspend fun upsert(length: BookLengthEntity) = Unit
    override suspend fun setPositions(bookUuid: String, positions: Int, measuredAtMillis: Long) = Unit
    override suspend fun delete(bookUuid: String) = Unit
}

private class Cache(private val paths: Map<String, String>) : ReaderLocalSource {
    override suspend fun getCachedEbookPath(bookUuid: String, bookType: BookType): String? = paths[bookUuid]?.takeIf { bookType == BookType.EBOOK }
    override suspend fun getReadingProgress(bookUuid: String): AppResult<PositionLocalModel?> = error("unused")
    override suspend fun saveReadingProgress(progress: PositionLocalModel): CompletableResult = error("unused")
    override fun getReaderSettings(): Flow<ReaderSettingsLocalModel> = error("unused")
    override suspend fun saveReaderSettings(settings: ReaderSettingsLocalModel): CompletableResult = error("unused")
    override fun getCustomFonts(): Flow<List<CustomReaderFontLocalModel>> = error("unused")
    override suspend fun saveCustomFonts(fonts: List<CustomReaderFontLocalModel>): CompletableResult = error("unused")
    override suspend fun isEbookCached(bookUuid: String, bookType: BookType): Boolean = error("unused")
    override suspend fun deleteEbookCache(bookUuid: String, bookType: BookType): Boolean = error("unused")
    override fun getCurrentlyReading(): CurrentlyReadingDomainModel? = error("unused")
    override fun observeCurrentlyReading(): Flow<CurrentlyReadingDomainModel?> = error("unused")
    override fun setCurrentlyReading(currentlyReading: CurrentlyReadingDomainModel) = error("unused")
    override fun clearCurrentlyReading() = error("unused")
    override fun observeCurrentlyReadingCleared(): Flow<Boolean> = error("unused")
}

private fun locator(
    files: List<DeviceFileEntity> = emptyList(),
    pages: Map<String, Int> = emptyMap(),
    cache: Map<String, String> = emptyMap(),
    ids: Map<String, String> = emptyMap(),
    converted: Set<String> = emptySet(),
) = ReaderKosyncBookLocator(
    Files(files), Lengths(pages), Cache(cache), KosyncFileIds { path -> ids[path] },
    object : EpubFileChecker {
        override suspend fun check(filePath: String) = EpubFileCheck.Valid
        override suspend fun isKindleConversion(filePath: String) = filePath in converted
    },
)

class ReaderKosyncBookLocatorTest {

    @Test
    fun `a library epub is found by its device file and its id as the library stores it`() = runTest {
        val found = locator(listOf(file("lib-1", "/lib/a.epub")), ids = mapOf("/lib/a.epub" to "id-a")).locate("lib-1")

        assertEquals("id-a", found?.documentId)
        assertEquals(KosyncFormat.Epub, found?.book?.format)
        assertEquals("/lib/a.epub", found?.book?.filePath)
        assertEquals("lib-1", found?.book?.entityId)
        assertEquals("lib-1", found?.book?.libraryBookId)
    }

    @Test
    fun `a pdf takes its page count from what the reader measured`() = runTest {
        val pdf = file("lib-2", "/lib/b.pdf", "ebook", "pdf")

        val measured = locator(listOf(pdf), pages = mapOf("lib-2" to 120), ids = mapOf("/lib/b.pdf" to "id-b")).locate("lib-2")
        val unmeasured = locator(listOf(pdf), ids = mapOf("/lib/b.pdf" to "id-b")).locate("lib-2")

        assertEquals(KosyncFormat.Pdf, measured?.book?.format)
        assertEquals(120, measured?.book?.pageCount)
        assertNull(unmeasured?.book?.pageCount)
    }

    @Test
    fun `a server book is found in the reader cache and has no library id`() = runTest {
        val found = locator(cache = mapOf("st-1" to "/cache/st-1.epub"), ids = mapOf("/cache/st-1.epub" to "id-s")).locate("st-1")

        assertEquals("id-s", found?.documentId)
        assertEquals("st-1", found?.book?.entityId)
        assertNull(found?.book?.libraryBookId)
        assertEquals(KosyncFormat.Epub, found?.book?.format)
    }

    @Test
    fun `a cached pdf is a pdf`() = runTest {
        val found = locator(cache = mapOf("st-2" to "/cache/st-2.pdf"), ids = mapOf("/cache/st-2.pdf" to "id-p")).locate("st-2")

        assertEquals(KosyncFormat.Pdf, found?.book?.format)
    }

    @Test
    fun `the library copy wins over the cache`() = runTest {
        val found = locator(
            files = listOf(file("lib-1", "/lib/a.epub")),
            cache = mapOf("lib-1" to "/cache/lib-1.epub"),
            ids = mapOf("/lib/a.epub" to "id-a", "/cache/lib-1.epub" to "id-c"),
        ).locate("lib-1")

        assertEquals("id-a", found?.documentId)
    }

    @Test
    fun `comics audiobooks unreadable files and unknown books are not for KOReader`() = runTest {
        val comic = file("c-1", "/lib/c.cbz", "ebook", "cbz")
        val audio = file("a-1", "/lib/a.m4b", "audiobook")

        val rig = locator(listOf(comic, audio, file("u-1", "/lib/u.epub")), cache = mapOf("x-1" to "/cache/x-1.cbz"), ids = mapOf("/lib/c.cbz" to "i", "/lib/a.m4b" to "i"))

        assertNull(rig.locate("c-1"))
        assertNull(rig.locate("a-1"))
        assertNull(rig.locate("u-1"), "the file cannot be read")
        assertNull(rig.locate("x-1"))
        assertNull(rig.locate("nobody"))
    }

    @Test
    fun `a library epub that was converted from a Kindle book is not located and is said to be converted`() = runTest {
        val converted = locator(listOf(file("lib-1", "/lib/a.epub")), ids = mapOf("/lib/a.epub" to "id-a"), converted = setOf("/lib/a.epub"))

        assertNull(converted.locate("lib-1"))
        assertEquals(true, converted.isConverted("lib-1"))
    }

    @Test
    fun `a cached epub converted from a Kindle book is the same`() = runTest {
        val converted = locator(cache = mapOf("srv-1" to "/cache/b.epub"), ids = mapOf("/cache/b.epub" to "id-b"), converted = setOf("/cache/b.epub"))

        assertNull(converted.locate("srv-1"))
        assertEquals(true, converted.isConverted("srv-1"))
    }

    @Test
    fun `an ordinary epub and a book with no file are not converted`() = runTest {
        val ordinary = locator(listOf(file("lib-1", "/lib/a.epub")), ids = mapOf("/lib/a.epub" to "id-a"))

        assertEquals("id-a", ordinary.locate("lib-1")?.documentId)
        assertEquals(false, ordinary.isConverted("lib-1"))
        assertEquals(false, ordinary.isConverted("nobody"))
    }

    @Test
    fun `a pdf is never asked whether it was converted`() = runTest {
        val pdf = locator(listOf(file("lib-1", "/lib/a.pdf", kind = "pdf")), ids = mapOf("/lib/a.pdf" to "id-p"), converted = setOf("/lib/a.pdf"))

        assertEquals("id-p", pdf.locate("lib-1")?.documentId)
        assertEquals(false, pdf.isConverted("lib-1"))
    }
}

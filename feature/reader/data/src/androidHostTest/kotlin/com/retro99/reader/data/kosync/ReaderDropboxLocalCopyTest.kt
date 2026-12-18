package com.retro99.reader.data.kosync

import com.github.michaelbull.result.Ok
import com.retro99.base.result.AppResult
import com.retro99.books.domain.model.BookType
import com.retro99.database.api.books.BookEntity
import com.retro99.database.api.books.BooksDatabase
import com.retro99.database.api.library.DeviceFileEntity
import com.retro99.database.api.library.DeviceFilesDatabase
import com.retro99.database.api.library.LibraryBookEntity
import com.retro99.database.api.library.LibraryBooksDatabase
import com.retro99.epub.api.EpubFileCheck
import com.retro99.epub.api.EpubFileChecker
import com.retro99.epub.api.EpubSpineReader
import com.retro99.epub.api.EpubTocEntry
import com.retro99.epub.api.OpenComic
import com.retro99.reader.data.source.ReaderLocalSource
import kotlinx.coroutines.test.runTest
import java.lang.reflect.Proxy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** QA-BUG-0561: the copy a Dropbox chapter reference is made from and resolved against is this phone's own file. */
class ReaderDropboxLocalCopyTest {

    /** An interface whose [answers] are by method name; every other call fails the test. */
    private inline fun <reified T> stub(answers: Map<String, (Array<Any?>) -> Any?>): T =
        Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, args ->
            answers[method.name]?.invoke(args ?: emptyArray()) ?: if (method.name in answers) null else error("unused: ${method.name}")
        } as T

    private val spines = object : EpubSpineReader {
        override suspend fun readSpineHrefs(filePath: String): AppResult<List<String>> = error("unused")
        override suspend fun readReadingOrderHrefs(filePath: String): AppResult<List<String>> = Ok(listOf("$filePath/a.xhtml", "$filePath/b.xhtml"))
        override suspend fun readChapterSource(filePath: String, href: String): AppResult<String?> = error("unused")
        override suspend fun readTableOfContents(filePath: String): AppResult<List<EpubTocEntry>> = Ok(listOf(EpubTocEntry("$filePath/b.xhtml", "Chapter Two")))
    }

    private val comics = object : EpubFileChecker {
        override suspend fun check(filePath: String) = EpubFileCheck.Valid
        override suspend fun openComic(filePath: String): OpenComic = object : OpenComic {
            override val pages = listOf("p1.jpg", "p2.jpg")
            override val rightToLeft = false
            override suspend fun page(index: Int): ByteArray? = null
            override fun close() = Unit
        }
    }

    private fun copy(
        deviceFiles: Map<String, String> = emptyMap(),
        cache: Map<String, String> = emptyMap(),
        book: BookEntity? = null,
        library: LibraryBookEntity? = null,
    ) = ReaderDropboxLocalCopy(
        deviceFiles = stub<DeviceFilesDatabase>(mapOf("getDeviceFiles" to { args ->
            listOfNotNull(deviceFiles[args[0]]?.let { path -> DeviceFileEntity(args[0] as String, "ebook", path, 1L, null, null, DeviceFileEntity.ORIGIN_IMPORT, "2026-11-15") })
        })),
        readerLocalSource = lazyOf(stub<ReaderLocalSource>(mapOf("getCachedEbookPath" to { args -> cache[args[0]]?.takeIf { args[1] == BookType.EBOOK } }))),
        spines = spines,
        files = comics,
        books = stub<BooksDatabase>(mapOf("getBookByUuid" to { book })),
        library = stub<LibraryBooksDatabase>(mapOf("getLibraryBookById" to { library })),
    )

    @Test
    fun `the twin's library file comes before the reader cache`() = runTest {
        val order = copy(deviceFiles = mapOf("twin" to "/lib"), cache = mapOf("twin" to "/cache")).readingOrder("twin")

        assertEquals(listOf("/lib/a.xhtml", "/lib/b.xhtml"), order)
    }

    @Test
    fun `a Dropbox download is read from the reader cache`() = runTest {
        val found = copy(cache = mapOf("0123" to "/cache/book.epub"))

        assertEquals(listOf("/cache/book.epub/a.xhtml", "/cache/book.epub/b.xhtml"), found.readingOrder("0123"))
        assertEquals("Chapter Two", found.chapterTitle("0123", "/cache/book.epub/b.xhtml#p4"))
        assertNull(found.chapterTitle("0123", "/cache/book.epub/a.xhtml"))
    }

    @Test
    fun `a PDF has its one place and a comic its pages and no copy has nothing`() = runTest {
        assertEquals(listOf("pdf"), copy(cache = mapOf("p" to "/cache/a.pdf")).readingOrder("p"))
        assertEquals(listOf("p1.jpg", "p2.jpg"), copy(cache = mapOf("c" to "/cache/a.cbz")).readingOrder("c"))
        assertNull(copy(cache = mapOf("c" to "/cache/a.cbz")).chapterTitle("c", "p1.jpg"))
        assertNull(copy().readingOrder("gone"))
        assertNull(copy().titleAndAuthor("gone"))
    }

    @Test
    fun `the book's own title comes from its library row when it has no shelf row`() = runTest {
        val twin = LibraryBookEntity("twin", "Emma", author = "Jane Austen", addedAt = "2026-11-15")

        assertEquals("Emma" to "Jane Austen", copy(library = twin).titleAndAuthor("twin"))
    }
}

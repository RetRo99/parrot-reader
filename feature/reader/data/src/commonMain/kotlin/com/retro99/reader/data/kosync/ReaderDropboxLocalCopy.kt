package com.retro99.reader.data.kosync

import com.github.michaelbull.result.get
import com.retro99.base.book.DropboxElementRef
import com.retro99.base.text.chapterHrefKey
import com.retro99.books.domain.model.BookType
import com.retro99.database.api.books.BooksDatabase
import com.retro99.database.api.library.DeviceFilesDatabase
import com.retro99.database.api.library.LibraryBooksDatabase
import com.retro99.epub.api.EpubFileChecker
import com.retro99.epub.api.EpubSpineReader
import com.retro99.reader.data.source.ReaderLocalSource
import com.retro99.server.api.DropboxLocalCopy
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

/**
 * A Dropbox book's copy on this phone: the library copy of its twin from the device files, else the reader's cache of the
 * Dropbox download, as [ReaderKosyncBookLocator] finds a book's file. The reading order is the one the reader opens a place in
 * (`EpubSpineReader.readReadingOrderHrefs`, the same list as `EpubPageList.readingOrder`); a PDF has its one `pdf` place, a
 * comic its pages.
 */
@Single(binds = [DropboxLocalCopy::class])
internal class ReaderDropboxLocalCopy(
    @Provided private val deviceFiles: DeviceFilesDatabase,
    // Lazy: the cache needs the platform's file downloader, which a sync pass must not build just to exist.
    private val readerLocalSource: Lazy<ReaderLocalSource>,
    @Provided private val spines: EpubSpineReader,
    @Provided private val files: EpubFileChecker,
    @Provided private val books: BooksDatabase,
    @Provided private val library: LibraryBooksDatabase,
) : DropboxLocalCopy {

    private suspend fun pathOf(bookId: String): String? =
        deviceFiles.getDeviceFiles(bookId).firstOrNull()?.filePath
            ?: BookType.entries.firstNotNullOfOrNull { type -> readerLocalSource.value.getCachedEbookPath(bookId, type) }

    private fun String.kind() = substringAfterLast('.', "").lowercase()

    override suspend fun readingOrder(bookId: String): List<String>? {
        val path = pathOf(bookId) ?: return null
        return when (path.kind()) {
            "pdf" -> listOf(PDF_HREF)
            in NOT_EPUB -> files.openComic(path)?.use { comic -> comic.pages }
            else -> spines.readReadingOrderHrefs(path).get()
        }
    }

    override suspend fun chapterTitle(bookId: String, href: String): String? {
        val path = pathOf(bookId)?.takeIf { it.kind() !in NOT_EPUB } ?: return null
        val file = chapterHrefKey(href)
        return spines.readTableOfContents(path).get()?.firstOrNull { entry -> chapterHrefKey(entry.href) == file }?.title
    }

    override suspend fun elementIds(bookId: String, href: String): List<String>? {
        val path = pathOf(bookId)?.takeIf { it.kind() !in NOT_EPUB } ?: return null
        return spines.readChapterSource(path, href).get()?.let(DropboxElementRef::idsOf)
    }

    override suspend fun titleAndAuthor(bookId: String): Pair<String, String?>? {
        books.getBookByUuid(bookId)?.let { book -> return book.title to book.authors.joinToString(", ") { it.name }.ifBlank { null } }
        return library.getLibraryBookById(bookId)?.let { book -> book.title to book.author }
    }

    private companion object {
        /** The reader's one place of a PDF (`PdfPosition.HREF`). */
        const val PDF_HREF = "pdf"
        val NOT_EPUB = setOf("pdf", "cbz", "cbr", "zip")
    }
}

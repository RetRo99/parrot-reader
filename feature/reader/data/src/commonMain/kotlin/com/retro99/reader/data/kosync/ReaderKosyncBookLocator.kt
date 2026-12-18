package com.retro99.reader.data.kosync

import com.retro99.books.data.KosyncFileIds
import com.retro99.books.data.kosyncKind
import com.retro99.books.domain.model.BookKind
import com.retro99.books.domain.model.BookType
import com.retro99.database.api.books.BookLengthDatabase
import com.retro99.database.api.library.DeviceFileEntity
import com.retro99.database.api.library.DeviceFilesDatabase
import com.retro99.reader.data.source.ReaderLocalSource
import com.retro99.epub.api.EpubFileChecker
import com.retro99.server.kosync.KosyncBook
import com.retro99.server.kosync.KosyncConvertedBooks
import com.retro99.server.kosync.KosyncBookLocator
import com.retro99.server.kosync.KosyncFormat
import com.retro99.server.kosync.KosyncLocatedBook
import kotlinx.coroutines.flow.first
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

/**
 * The original file of a book, wherever it came from: a library copy (local import, OPDS, Parrot Cloud, Dropbox imported to the
 * library) from the device files, else the reader's cache (Storyteller, Audiobookshelf and Dropbox downloads). Both are the
 * downloaded or imported bytes unchanged, which is what KOReader hashes; a MOBI is stored converted and will not match.
 */
@Single(binds = [KosyncBookLocator::class, KosyncConvertedBooks::class])
internal class ReaderKosyncBookLocator(
    @Provided private val deviceFiles: DeviceFilesDatabase,
    @Provided private val bookLengths: BookLengthDatabase,
    private val readerLocalSource: ReaderLocalSource,
    @Provided private val fileIds: KosyncFileIds,
    @Provided private val epubFileChecker: EpubFileChecker,
) : KosyncBookLocator, KosyncConvertedBooks {

    override suspend fun isConverted(bookUuid: String): Boolean {
        val (path, format) = fileOf(bookUuid)?.second ?: return false
        return format == KosyncFormat.Epub && epubFileChecker.isKindleConversion(path)
    }

    /** The library copy first, else the reader's cache: (true for a library copy) to (path, format). */
    private suspend fun fileOf(bookUuid: String): Pair<Boolean, Pair<String, KosyncFormat>>? {
        deviceFiles.getDeviceFiles(bookUuid).mapNotNull { file -> file.format()?.let { file.filePath to it } }.firstOrNull()
            ?.let { return true to it }
        return readerLocalSource.getCachedEbookPath(bookUuid, BookType.EBOOK)?.let { cached -> cached.formatOfPath()?.let { false to (cached to it) } }
    }

    override suspend fun locate(bookUuid: String): KosyncLocatedBook? {
        val (isLibrary, file) = fileOf(bookUuid) ?: return null
        val (path, format) = file
        // A MOBI or AZW3 is stored converted: KOReader has the original, the id would never match, so it is no book here.
        if (format == KosyncFormat.Epub && epubFileChecker.isKindleConversion(path)) return null
        val documentId = fileIds.idOf(path) ?: return null
        val pages = if (format == KosyncFormat.Pdf) bookLengths.observeAll().first().firstOrNull { it.bookUuid == bookUuid }?.pages else null
        return KosyncLocatedBook(
            documentId = documentId,
            book = KosyncBook(
                entityId = bookUuid,
                libraryBookId = bookUuid.takeIf { isLibrary },
                format = format,
                filePath = path,
                pageCount = pages?.takeIf { it >= 1 },
            ),
        )
    }

    private fun DeviceFileEntity.format(): KosyncFormat? = when (kosyncKind()) {
        BookKind.PDF -> KosyncFormat.Pdf
        BookKind.EPUB -> KosyncFormat.Epub
        else -> null
    }

    /** The reader cache keeps the file's own extension; anything that is not a PDF or a comic is an EPUB. */
    private fun String.formatOfPath(): KosyncFormat? = when (substringAfterLast('.', "").lowercase()) {
        "pdf" -> KosyncFormat.Pdf
        "cbz", "cbr", "zip" -> null
        else -> KosyncFormat.Epub
    }
}

package com.retro99.books.data

import com.retro99.analytics.api.Analytics
import com.retro99.books.domain.BookExcerpt
import com.retro99.books.domain.BookExcerptReader
import com.retro99.books.domain.excerptFromPdfPages
import com.retro99.epub.api.EpubSpineReader
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single
import platform.Foundation.NSFileManager
import platform.Foundation.NSURL
import platform.PDFKit.PDFDocument

/**
 * Reads the first lines of an own book on the iPhone (QA-BUG-2901): an EPUB through the shared zip reader ([epubExcerpt], what the read-aloud
 * chapters use), a PDF's first pages through PDFKit. The whole read ends after [EXCERPT_READ_TIMEOUT_MS], with "text preview unavailable" as its answer.
 */
@Single(binds = [BookExcerptReader::class])
internal class IosBookExcerptReader(
    @Provided private val spine: EpubSpineReader,
    @Provided private val analytics: Analytics,
) : BookExcerptReader {
    override suspend fun read(filePath: String, isPdf: Boolean): BookExcerpt? = readExcerptBounded(analytics) {
        if (!NSFileManager.defaultManager.fileExistsAtPath(filePath)) null else if (isPdf) pdf(filePath) else epubExcerpt(spine, filePath)
    }

    private suspend fun pdf(path: String): BookExcerpt? {
        // The constructor fails for a file PDFKit can't open; a PDF that needs a password was already refused at import.
        val document = runCatching { PDFDocument(uRL = NSURL.fileURLWithPath(path)) }.getOrNull()?.takeUnless { it.isLocked() } ?: return null
        val readJob = currentCoroutineContext()
        return excerptFromPdfPages(
            pdfPageTexts(document.pageCount.toInt(), { index -> document.pageAtIndex(index.toULong())?.numberOfCharacters?.toInt() ?: 0 }) { index ->
                readJob.ensureActive()
                document.pageAtIndex(index.toULong())?.string.orEmpty()
            },
        )
    }
}

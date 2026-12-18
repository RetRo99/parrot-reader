package com.retro99.books.data

import com.github.michaelbull.result.getOrElse
import com.retro99.analytics.api.Analytics
import com.retro99.analytics.api.DiagnosticContext
import com.retro99.books.domain.BookExcerpt
import com.retro99.books.domain.EXCERPT_DOCUMENT_BYTES
import com.retro99.books.domain.excerptDocumentFromHtml
import com.retro99.books.domain.firstExcerpt
import com.retro99.epub.api.EpubSpineReader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout

// The bounds of reading an own book's first lines, the same on every platform.
internal const val EXCERPT_PDF_PAGES = 12
internal const val EXCERPT_EPUB_DOCUMENTS = 12
internal const val EXCERPT_PDF_PAGE_CHARS = 100_000 // a hard cap on the text taken from one page
internal const val EXCERPT_READ_TIMEOUT_MS = 5_000L // the whole excerpt, PDF or EPUB

/**
 * The first lines of an EPUB through the shared zip reader (iPhone and web): the first [EXCERPT_EPUB_DOCUMENTS] documents of its reading order, each cut at
 * [com.retro99.books.domain.EXCERPT_DOCUMENT_BYTES] by [excerptDocumentFromHtml], as Android's Readium reader takes them. Null when the file does not open or no document has prose.
 */
internal suspend fun epubExcerpt(spine: EpubSpineReader, filePath: String): BookExcerpt? {
    val hrefs = spine.readReadingOrderHrefs(filePath).getOrElse { return null }
    for (href in hrefs.take(EXCERPT_EPUB_DOCUMENTS)) {
        val html = spine.readChapterSourcePrefix(filePath, href, EXCERPT_DOCUMENT_BYTES).getOrElse { null } ?: continue
        firstExcerpt(sequenceOf(excerptDocumentFromHtml(html)))?.let { return it }
    }
    return null
}

/**
 * The text of a PDF's first pages for [com.retro99.books.domain.excerptFromPdfPages], read as it asks for them (it stops at the first page with prose). A reader
 * that can tell a page's size before reading it ([pageLength], characters) passes over a page above [EXCERPT_PDF_PAGE_CHARS] without reading its text (QA-BUG-2926).
 */
internal fun pdfPageTexts(pageCount: Int, pageLength: (Int) -> Int, pageText: (Int) -> String): Sequence<String> =
    (0 until minOf(EXCERPT_PDF_PAGES, pageCount)).asSequence().map { index ->
        if (pageLength(index) > EXCERPT_PDF_PAGE_CHARS) "" else pageText(index).take(EXCERPT_PDF_PAGE_CHARS).replace("\r\n", "\n").replace('\r', '\n')
    }

/**
 * Runs [read] within [EXCERPT_READ_TIMEOUT_MS] and logs what went wrong: "text preview unavailable" ([BookExcerpt.NoText]) when it ran out of time, null (no
 * excerpt block) when it failed, as the book card says each.
 */
internal suspend fun readExcerptBounded(analytics: Analytics, dispatcher: CoroutineDispatcher = Dispatchers.Default, read: suspend () -> BookExcerpt?): BookExcerpt? = try {
    boundedExcerpt(
        EXCERPT_READ_TIMEOUT_MS,
        dispatcher,
        onTimeout = { analytics.logException(IllegalStateException("reading the first lines took over $EXCERPT_READ_TIMEOUT_MS ms"), DiagnosticContext(operation = "read_book_excerpt", outcome = "timeout")) },
        onError = { analytics.logException(it, DiagnosticContext(operation = "read_book_excerpt", outcome = "failed")) },
        work = read,
    )
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    // A protected or damaged file already failed import; the card then shows no excerpt block.
    analytics.logException(e, DiagnosticContext(operation = "read_book_excerpt", outcome = "failed"))
    null
}

/**
 * Runs [work] and gives its answer, or ends after [timeoutMs] with [BookExcerpt.NoText] (the card says the text preview is unavailable). The work
 * runs in its own scope, so a call that never looks at cancellation (PDFBox's parser, a stuck Readium stream, PDFKit) cannot hold the caller past the limit:
 * it is given up on, and its thread ends when the call does.
 */
internal suspend fun boundedExcerpt(
    timeoutMs: Long,
    dispatcher: CoroutineDispatcher = Dispatchers.Default,
    onTimeout: () -> Unit = {},
    onError: (Throwable) -> Unit = {},
    work: suspend () -> BookExcerpt?,
): BookExcerpt? {
    val job = CoroutineScope(dispatcher).async { work() }
    try {
        return withTimeout(timeoutMs) { job.await() }
    } catch (e: TimeoutCancellationException) {
        currentCoroutineContext().ensureActive() // the caller's own timeout or cancellation is not this one
        onTimeout()
        return BookExcerpt.NoText
    } catch (e: Error) {
        // An Error of the detached job (OutOfMemoryError on a huge page, a missing optional decoder class) would crash setup through await().
        onError(e)
        return BookExcerpt.NoText
    } finally {
        job.cancel()
    }
}

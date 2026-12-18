@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package com.retro99.books.data

import com.retro99.analytics.api.Analytics
import com.retro99.books.domain.BookExcerpt
import com.retro99.books.domain.BookExcerptReader
import com.retro99.books.domain.excerptFromPdfPages
import com.retro99.epub.api.EpubSpineReader
import kotlin.js.Promise
import kotlinx.coroutines.await
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

// book-import.mjs: the text of a library PDF's first pages, one string with a form feed between pages (pdf.js, the PDF reader's own library); null for no PDF or a password.
// `false`: the text preview is unavailable (a PDF over the size cap, or pdf.js too slow); the signal lets the read go when Kotlin gives up on it.
private fun jsPdfPageTexts(path: String, count: Int, signal: JsAny): Promise<JsAny?> =
    js("(globalThis.parrotBooks ? globalThis.parrotBooks.pdfPageTexts(path, count, signal) : Promise.resolve(null))")
private fun jsAbortController(): JsAny = js("new AbortController()")
private fun jsSignal(controller: JsAny): JsAny = js("controller.signal")
private fun jsAbort(controller: JsAny) { js("controller.abort()") }
private fun jsIsFalse(value: JsAny?): Boolean = js("value === false")
private fun jsText(value: JsAny?): String? = js("value == null ? null : String(value)")
private fun jsExists(path: String): Boolean = js("!!(globalThis.parrotBooks && globalThis.parrotBooks.exists(path))")

/**
 * Reads the first lines of an own book on the web (QA-BUG-2901): an EPUB through the shared zip reader ([epubExcerpt]), a PDF's first pages
 * through pdf.js (the web reader already loads it, so no second PDF library). The whole read ends after [EXCERPT_READ_TIMEOUT_MS].
 */
@Single(binds = [BookExcerptReader::class])
internal class WebBookExcerptReader(
    @Provided private val spine: EpubSpineReader,
    @Provided private val analytics: Analytics,
) : BookExcerptReader {
    override suspend fun read(filePath: String, isPdf: Boolean): BookExcerpt? = readExcerptBounded(analytics) {
        if (!jsExists(filePath)) null else if (isPdf) pdf(filePath) else epubExcerpt(spine, filePath)
    }

    private suspend fun pdf(path: String): BookExcerpt? {
        val controller = jsAbortController()
        val answer = try {
            jsPdfPageTexts(path, EXCERPT_PDF_PAGES, jsSignal(controller)).await<JsAny?>()
        } finally {
            jsAbort(controller) // the bound ending this read, or the caller leaving, lets pdf.js's loading task go
        }
        if (jsIsFalse(answer)) return BookExcerpt.NoText
        val pages = jsText(answer) ?: return null
        return excerptFromPdfPages(
            pages.split('\u000c').asSequence().map { it.take(EXCERPT_PDF_PAGE_CHARS).replace("\r\n", "\n").replace('\r', '\n') },
        )
    }
}
